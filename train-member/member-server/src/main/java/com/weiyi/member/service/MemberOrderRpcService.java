package com.weiyi.member.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.business.api.api.OrderApi;
import com.weiyi.business.api.dto.OrderCreateCmd;
import com.weiyi.business.api.dto.OrderDTO;
import com.weiyi.business.api.dto.OrderItemDTO;
import com.weiyi.business.api.dto.OrderPassengerCmd;
import com.weiyi.business.api.dto.OrderQuery;
import com.weiyi.business.api.dto.RefundApplyCmd;
import com.weiyi.business.api.dto.RefundBatchDTO;
import com.weiyi.business.api.dto.TicketDTO;
import com.weiyi.common.core.constant.StatusConsts;
import com.weiyi.common.core.exception.BusinessException;
import com.weiyi.common.core.exception.ErrorCode;
import com.weiyi.common.core.result.PageResult;
import com.weiyi.common.core.util.BizAssert;
import com.weiyi.common.core.util.JacksonUtil;
import com.weiyi.common.mq.core.MqConst;
import com.weiyi.common.mq.core.MqSender;
import com.weiyi.common.mq.event.RefundRetryEvent;
import com.weiyi.member.api.dto.MemberOperationResultDTO;
import com.weiyi.member.api.dto.MemberOrderDTO;
import com.weiyi.member.api.dto.MemberOrderItemDTO;
import com.weiyi.member.api.dto.MemberRefundResultDTO;
import com.weiyi.member.api.dto.OrderBizCreateCmd;
import com.weiyi.member.api.dto.OrderBizRefundCmd;
import com.weiyi.member.config.MemberProperties;
import com.weiyi.member.infra.entity.MOperationRecord;
import com.weiyi.member.infra.entity.MPassenger;
import com.weiyi.member.infra.mapper.MOperationRecordMapper;
import com.weiyi.member.infra.mapper.MPassengerMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * AI 工具层的订单 RPC 服务（memberId 由调用方以参数传入，不依赖登录态）。
 *
 * <p>写接口按 idempotencyKey 幂等：先插 PROCESSING 占位行（唯一键挡并发），
 * 执行完转 SUCCESS/FAILED；同一幂等键重复调用直接回放结果，绝不重复下单/退款。
 * 崩溃落在"业务已执行、记录未更新"之间时记录停在 PROCESSING，
 * {@link #queryOperationResult} 返回 UNKNOWN，交由调用方对账而不是盲目重试。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemberOrderRpcService {

    /** 操作类型 */
    private static final int OP_CREATE = 1;
    private static final int OP_REFUND = 2;

    /** 幂等记录状态 */
    private static final int ST_PROCESSING = 0;
    private static final int ST_SUCCESS = 1;
    private static final int ST_FAILED = 2;

    /** RPC 分页硬上限：每页最多 20 条，避免明细回填放大成过多跨服务调用 */
    private static final long PAGE_SIZE_MAX = 20;
    private static final int IDEMPOTENCY_KEY_MAX = 64;

    private static final Map<Integer, String> ORDER_STATUS_NAMES = Map.of(
            0, "待支付", 1, "已支付", 2, "已出行", 3, "已完成", 4, "已取消", 5, "退款中", 6, "已关闭");
    private static final Map<Integer, String> ITEM_STATUS_NAMES = Map.of(
            0, "待支付", 1, "已支付", 2, "已出行", 3, "退款中", 4, "已退款", 5, "退款失败");
    private static final Map<Integer, String> SEAT_TYPE_NAMES = Map.of(
            1, "商务座", 2, "一等座", 3, "二等座", 4, "硬卧", 5, "硬座");

    private final OrderApi orderApi;
    private final TicketBizService ticketBizService;
    private final MOperationRecordMapper operationRecordMapper;
    private final MPassengerMapper passengerMapper;
    private final MemberProperties properties;
    private final MqSender mqSender;

    /** 当前账户订单分页：订单域分页不带明细，这里按单回填——AI 退票要用的 itemRef 依赖明细可退标记 */
    public PageResult<MemberOrderDTO> list(long memberId, List<Integer> orderStatus, long pageNum, long pageSize) {
        long pn = pageNum < 1 ? 1 : pageNum;
        long ps = pageSize < 1 ? 5 : Math.min(pageSize, PAGE_SIZE_MAX);
        OrderQuery query = new OrderQuery();
        query.setMemberId(memberId);
        query.setOrderStatuses(orderStatus);
        query.setPageNum(pn);
        query.setPageSize(ps);
        PageResult<OrderDTO> page = orderApi.page(query);
        List<MemberOrderDTO> views = new ArrayList<>(page.getList().size());
        for (OrderDTO order : page.getList()) {
            views.add(toView(enrich(order, memberId)));
        }
        log.info("AI 订单列表：memberId={} status={} 第 {} 页 命中 {} 条/共 {} 条",
                memberId, orderStatus, pn, views.size(), page.getTotal());
        return PageResult.of(page.getTotal(), pn, ps, views);
    }

    public MemberOrderDTO detail(long orderId, long memberId) {
        return toView(enrich(orderApi.detail(orderId, memberId), memberId));
    }

    /** 订单域分页与下单响应都不带明细，按单详情补齐（归属由订单域按 memberId 校验） */
    private OrderDTO enrich(OrderDTO order, long memberId) {
        if (order == null || (order.getItems() != null && !order.getItems().isEmpty())) {
            return order;
        }
        OrderDTO full = orderApi.detail(order.getId(), memberId);
        return full == null ? order : full;
    }

    public MemberOrderDTO create(OrderBizCreateCmd cmd) {
        BizAssert.notNull(cmd.getMemberId(), ErrorCode.PARAM_ERROR);
        Claim claim = claim(cmd.getIdempotencyKey(), OP_CREATE, cmd.getMemberId());
        if (claim.replay()) {
            return replayCreate(claim.record());
        }
        try {
            MemberOrderDTO result = doCreate(cmd);
            finish(claim.record().getId(), ST_SUCCESS, result.getOrderNo(), null, null, JacksonUtil.toJson(result));
            return result;
        } catch (BusinessException e) {
            finish(claim.record().getId(), ST_FAILED, null, String.valueOf(e.getCode()), e.getMessage(), null);
            throw e;
        } catch (RuntimeException e) {
            // 结果不明：记录留在 PROCESSING，调用方按幂等键查询后对账，不在此处武断置失败
            log.warn("AI 下单结果不明（保留执行中记录待对账）：key={} member={}",
                    cmd.getIdempotencyKey(), cmd.getMemberId(), e);
            throw e;
        }
    }

    private MemberOrderDTO doCreate(OrderBizCreateCmd cmd) {
        int count = cmd.getPassengerIds().size();
        // ① 实时余票与票价复核（绕过缓存；预检不锁库存，最终库存以订单域锁座为准）
        List<TicketDTO> rows = ticketBizService.queryDetail(cmd.getRideDate(), cmd.getTrainCode(),
                cmd.getFromStation(), cmd.getToStation());
        TicketDTO seatRow = rows.stream()
                .filter(row -> cmd.getSeatType().equals(row.getSeatType()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.TRAIN_NOT_EXISTS, "该车次无此席别"));
        BizAssert.isTrue(seatRow.getRemaining() != null && seatRow.getRemaining() >= count,
                ErrorCode.TICKET_NOT_ENOUGH);
        BigDecimal amount = seatRow.getPrice() == null ? null
                : seatRow.getPrice().multiply(BigDecimal.valueOf(count));
        BizAssert.isTrue(amount != null && cmd.getExpectedAmount().compareTo(amount) == 0,
                ErrorCode.ORDER_STATUS_ERROR, "票价已变化，请重新确认后下单");

        // ② 乘车人归属校验 + 快照（订单域不再回查会员库）
        OrderCreateCmd createCmd = new OrderCreateCmd();
        createCmd.setMemberId(cmd.getMemberId());
        createCmd.setRideDate(cmd.getRideDate());
        createCmd.setTrainCode(cmd.getTrainCode());
        createCmd.setFromStation(cmd.getFromStation());
        createCmd.setToStation(cmd.getToStation());
        createCmd.setSeatType(cmd.getSeatType());
        createCmd.setPassengers(buildPassengerSnapshot(cmd.getMemberId(), cmd.getPassengerIds()));

        // ③ 订单域下单（内部同步锁座 + 落库 + 超时关单延迟消息）
        OrderDTO order = orderApi.createOrder(createCmd);
        log.info("AI 下单完成：key={} member={} orderNo={} 金额={}",
                cmd.getIdempotencyKey(), cmd.getMemberId(), order.getOrderNo(), order.getTotalAmount());

        // ④ 精准失效余票缓存
        ticketBizService.evictTicketCache(cmd.getRideDate(), cmd.getFromStation(), cmd.getToStation());
        // 下单响应不带明细，按快照补齐，保证幂等回放与首次返回结构一致
        return toView(enrich(order, cmd.getMemberId()));
    }

    private List<OrderPassengerCmd> buildPassengerSnapshot(long memberId, List<Long> passengerIds) {
        List<MPassenger> passengers = passengerMapper.selectBatchIds(passengerIds);
        passengers.removeIf(p -> !belongsTo(p, memberId));
        if (passengers.size() != passengerIds.size()) {
            log.warn("乘车人归属校验失败：member={} 传入 {} 个，归属匹配 {} 个：ids={}",
                    memberId, passengerIds.size(), passengers.size(), passengerIds);
            throw new BusinessException(ErrorCode.PASSENGER_NOT_EXISTS);
        }
        Map<Long, MPassenger> byId = passengers.stream()
                .collect(Collectors.toMap(MPassenger::getId, Function.identity()));
        return passengerIds.stream().map(id -> {
            MPassenger p = byId.get(id);
            OrderPassengerCmd snapshot = new OrderPassengerCmd();
            snapshot.setPassengerId(p.getId());
            snapshot.setName(p.getName());
            snapshot.setIdCardNo(p.getIdCardNo());
            snapshot.setTicketType(p.getPassengerType());
            return snapshot;
        }).toList();
    }

    private static boolean belongsTo(MPassenger passenger, long memberId) {
        return passenger.getMemberId() != null && passenger.getMemberId() == memberId;
    }

    public MemberRefundResultDTO refund(OrderBizRefundCmd cmd) {
        BizAssert.notNull(cmd.getMemberId(), ErrorCode.PARAM_ERROR);
        Claim claim = claim(cmd.getIdempotencyKey(), OP_REFUND, cmd.getMemberId());
        if (claim.replay()) {
            return replayRefund(claim.record());
        }
        try {
            MemberRefundResultDTO result = doRefund(cmd);
            finish(claim.record().getId(), ST_SUCCESS, result.getBatchNo(), null, null, JacksonUtil.toJson(result));
            return result;
        } catch (BusinessException e) {
            finish(claim.record().getId(), ST_FAILED, null, String.valueOf(e.getCode()), e.getMessage(), null);
            throw e;
        } catch (RuntimeException e) {
            log.warn("AI 退票结果不明（保留执行中记录待对账）：key={} member={}",
                    cmd.getIdempotencyKey(), cmd.getMemberId(), e);
            throw e;
        }
    }

    private MemberRefundResultDTO doRefund(OrderBizRefundCmd cmd) {
        // 归属与状态复核（订单域按 memberId 校验归属，不一致按订单不存在处理）
        OrderDTO order = orderApi.detail(cmd.getOrderId(), cmd.getMemberId());
        BizAssert.isTrue(order.getOrderStatus() != null && order.getOrderStatus() == StatusConsts.ORDER_PAID,
                ErrorCode.ORDER_STATUS_ERROR, "仅已支付订单可退票");
        BizAssert.isTrue(order.getArrivalTime() == null || LocalDateTime.now().isBefore(order.getArrivalTime()),
                ErrorCode.ORDER_STATUS_ERROR, "车次已到达，不可退票");

        // 逐明细复核可退性并累计应退金额（与订单域申请口径一致：已支付/退款失败可退，按明细票价全退）
        Map<Long, OrderItemDTO> items = order.getItems() == null ? Map.of() : order.getItems().stream()
                .collect(Collectors.toMap(OrderItemDTO::getId, Function.identity()));
        List<Long> itemIds = new ArrayList<>(cmd.getItemIds());
        BigDecimal total = BigDecimal.ZERO;
        for (Long itemId : itemIds) {
            OrderItemDTO item = items.get(itemId);
            BizAssert.notNull(item, ErrorCode.ITEM_NOT_REFUNDABLE);
            BizAssert.isTrue(item.getItemStatus() != null
                            && (item.getItemStatus() == StatusConsts.ITEM_PAID
                            || item.getItemStatus() == StatusConsts.ITEM_REFUND_FAILED),
                    ErrorCode.ITEM_NOT_REFUNDABLE);
            total = total.add(item.getPrice() == null ? BigDecimal.ZERO : item.getPrice());
        }
        if (cmd.getExpectedRefundAmount() != null) {
            BizAssert.isTrue(cmd.getExpectedRefundAmount().compareTo(total) == 0,
                    ErrorCode.ITEM_NOT_REFUNDABLE, "应退金额已变化，请重新确认后退票");
        }

        // ③ 退票异步受理：订单域申请（明细转退款中+批次落库）→ 投递执行消息即返回；
        //    入账与确认由 business 消费 T_REFUND_RETRY 驱动（失败重投，穷尽置退款失败终态），扫描兜底
        RefundApplyCmd applyCmd = new RefundApplyCmd();
        applyCmd.setMemberId(cmd.getMemberId());
        applyCmd.setOrderId(cmd.getOrderId());
        applyCmd.setItemIds(itemIds);
        RefundBatchDTO batch = orderApi.applyRefund(applyCmd);
        RefundRetryEvent event = new RefundRetryEvent();
        event.setBatchNo(batch.getBatchNo());
        mqSender.sendQuietly(MqConst.TOPIC_REFUND_RETRY, null, batch.getBatchNo(), event);
        log.info("AI 退票受理：key={} member={} orderNo={} 批次={} 应退={}",
                cmd.getIdempotencyKey(), cmd.getMemberId(), batch.getOrderNo(), batch.getBatchNo(),
                batch.getRefundAmount());

        MemberRefundResultDTO result = new MemberRefundResultDTO();
        result.setBatchNo(batch.getBatchNo());
        result.setRefundAmount(batch.getRefundAmount());
        return result;
    }

    /** 占位结果：replay=true 表示幂等键已被占用，须回放既有记录而不能重复执行 */
    private record Claim(MOperationRecord record, boolean replay) {
    }

    /**
     * 占位：新建幂等记录。并发同键由唯一索引裁决，插入失败即说明另一个请求已抢先占位。
     */
    private Claim claim(String key, int opType, Long memberId) {
        BizAssert.notNull(key, ErrorCode.PARAM_ERROR);
        BizAssert.isTrue(key.length() <= IDEMPOTENCY_KEY_MAX, ErrorCode.PARAM_ERROR, "幂等键过长");
        MOperationRecord existing = findByKey(key);
        if (existing != null) {
            return new Claim(existing, true);
        }
        MOperationRecord row = new MOperationRecord();
        row.setIdempotencyKey(key);
        row.setOpType(opType);
        row.setMemberId(memberId);
        row.setStatus(ST_PROCESSING);
        try {
            operationRecordMapper.insert(row);
            return new Claim(row, false);
        } catch (DuplicateKeyException e) {
            log.info("幂等键并发命中，转入回放：key={}", key);
            MOperationRecord winner = findByKey(key);
            if (winner == null) {
                // 唯一键冲突却查不到：极端的并发删除窗口，宁可拒绝也不重复执行
                throw new BusinessException(ErrorCode.ORDER_STATUS_ERROR, "请求正在处理中，请稍后重试");
            }
            return new Claim(winner, true);
        }
    }

    private MOperationRecord findByKey(String key) {
        return operationRecordMapper.selectOne(Wrappers.<MOperationRecord>lambdaQuery()
                .eq(MOperationRecord::getIdempotencyKey, key));
    }

    private void finish(Long id, int status, String bizNo, String errorCode, String message, String resultJson) {
        MOperationRecord update = new MOperationRecord();
        update.setId(id);
        update.setStatus(status);
        update.setBizNo(bizNo);
        update.setErrorCode(errorCode);
        update.setMessage(message);
        update.setResultJson(resultJson);
        operationRecordMapper.updateById(update);
    }

    private MemberOrderDTO replayCreate(MOperationRecord record) {
        if (record.getStatus() == ST_SUCCESS) {
            log.info("幂等回放下单结果：key={} orderNo={}", record.getIdempotencyKey(), record.getBizNo());
            return JacksonUtil.fromJson(record.getResultJson(), MemberOrderDTO.class);
        }
        if (record.getStatus() == ST_FAILED) {
            throw new BusinessException(parseCode(record.getErrorCode()),
                    record.getMessage() == null ? "下单失败" : record.getMessage());
        }
        throw new BusinessException(ErrorCode.ORDER_STATUS_ERROR, "下单请求处理中，请稍后查询结果");
    }

    private MemberRefundResultDTO replayRefund(MOperationRecord record) {
        if (record.getStatus() == ST_SUCCESS) {
            log.info("幂等回放退票结果：key={} batchNo={}", record.getIdempotencyKey(), record.getBizNo());
            return JacksonUtil.fromJson(record.getResultJson(), MemberRefundResultDTO.class);
        }
        if (record.getStatus() == ST_FAILED) {
            throw new BusinessException(parseCode(record.getErrorCode()),
                    record.getMessage() == null ? "退票失败" : record.getMessage());
        }
        throw new BusinessException(ErrorCode.ORDER_STATUS_ERROR, "退票请求处理中，请稍后查询结果");
    }

    private static int parseCode(String code) {
        try {
            return code == null ? ErrorCode.PARAM_ERROR.getCode() : Integer.parseInt(code);
        } catch (NumberFormatException e) {
            return ErrorCode.PARAM_ERROR.getCode();
        }
    }

    /** 崩溃恢复对账：按幂等键返回业务侧最终状态（NOT_PROCESSED 才允许同键重试） */
    public MemberOperationResultDTO queryOperationResult(String idempotencyKey) {
        MemberOperationResultDTO result = new MemberOperationResultDTO();
        MOperationRecord record = idempotencyKey == null ? null : findByKey(idempotencyKey);
        if (record == null) {
            result.setStatus("NOT_PROCESSED");
            result.setMessage("该幂等键无执行记录");
            return result;
        }
        result.setBizNo(record.getBizNo());
        result.setErrorCode(record.getErrorCode());
        result.setMessage(record.getMessage());
        result.setStatus(switch (record.getStatus()) {
            case ST_SUCCESS -> "SUCCESS";
            case ST_FAILED -> "FAILED";
            default -> "UNKNOWN";
        });
        return result;
    }


    /** 订单域 DTO → RPC 视图：补状态名、席别名，并给出可退标记与预计可退金额 */
    private MemberOrderDTO toView(OrderDTO order) {
        MemberOrderDTO view = new MemberOrderDTO();
        view.setOrderId(order.getId());
        view.setOrderNo(order.getOrderNo());
        view.setOrderStatus(order.getOrderStatus());
        view.setOrderStatusName(ORDER_STATUS_NAMES.getOrDefault(order.getOrderStatus(), "未知状态"));
        view.setRideDate(order.getRideDate());
        view.setTrainCode(order.getTrainCode());
        view.setFromStation(order.getFromStation());
        view.setFromName(order.getFromName());
        view.setToStation(order.getToStation());
        view.setToName(order.getToName());
        view.setDepartureTime(order.getDepartureTime());
        view.setTotalAmount(order.getTotalAmount());
        view.setPayDeadline(payDeadline(order));
        view.setItems(order.getItems() == null ? List.of()
                : order.getItems().stream().map(item -> toItemView(order, item)).toList());
        return view;
    }

    private MemberOrderItemDTO toItemView(OrderDTO order, OrderItemDTO item) {
        MemberOrderItemDTO view = new MemberOrderItemDTO();
        view.setOrderItemId(item.getId());
        view.setPassengerId(item.getPassengerId());
        view.setPassengerName(item.getPassengerName());
        view.setPassengerType(item.getTicketType());
        view.setSeatType(item.getSeatType());
        view.setSeatTypeName(SEAT_TYPE_NAMES.getOrDefault(item.getSeatType(), "未知席别"));
        view.setCarriageNo(item.getCarriageNo() == null ? null : String.valueOf(item.getCarriageNo()));
        view.setSeatNo(item.getSeatNo());
        view.setPrice(item.getPrice());
        view.setItemStatus(item.getItemStatus());
        view.setItemStatusName(ITEM_STATUS_NAMES.getOrDefault(item.getItemStatus(), "未知状态"));
        // 可退口径与订单域申请一致：订单已支付 + 明细已支付/退款失败 + 车未到达；预计金额按明细票价全退
        boolean refundable = order.getOrderStatus() != null && order.getOrderStatus() == StatusConsts.ORDER_PAID
                && item.getItemStatus() != null && (item.getItemStatus() == StatusConsts.ITEM_PAID
                || item.getItemStatus() == StatusConsts.ITEM_REFUND_FAILED)
                && (order.getArrivalTime() == null || LocalDateTime.now().isBefore(order.getArrivalTime()));
        view.setRefundable(refundable);
        view.setRefundAmount(refundable ? item.getPrice() : null);
        return view;
    }

    /** 待支付订单给出支付截止时间（与业务域 pay-timeout-minutes 对齐） */
    private LocalDateTime payDeadline(OrderDTO order) {
        if (order.getOrderStatus() == null || order.getOrderStatus() != StatusConsts.ORDER_WAIT_PAY) {
            return null;
        }
        LocalDateTime created = order.getCreatedAt() == null ? LocalDateTime.now() : order.getCreatedAt();
        return created.plusMinutes(properties.getPayTimeoutMinutes());
    }
}
