package com.weiyi.member.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.weiyi.business.api.api.OrderApi;
import com.weiyi.business.api.dto.OrderCreateCmd;
import com.weiyi.business.api.dto.OrderDTO;
import com.weiyi.business.api.dto.OrderItemDTO;
import com.weiyi.business.api.dto.OrderPassengerCmd;
import com.weiyi.business.api.dto.RefundBatchDTO;
import com.weiyi.business.api.dto.TicketDTO;
import com.weiyi.common.core.exception.BusinessException;
import com.weiyi.common.core.exception.ErrorCode;
import com.weiyi.common.core.result.PageResult;
import com.weiyi.member.api.dto.MemberOrderDTO;
import com.weiyi.member.api.dto.OrderBizCreateCmd;
import com.weiyi.member.api.dto.OrderBizRefundCmd;
import com.weiyi.member.config.MemberProperties;
import com.weiyi.member.infra.entity.MOperationRecord;
import com.weiyi.member.infra.entity.MPassenger;
import com.weiyi.member.infra.mapper.MOperationRecordMapper;
import com.weiyi.member.infra.mapper.MPassengerMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 订单 RPC 服务：幂等键只执行一次、期望金额不符即拒绝、非本人订单不可退、
 * 幂等键状态查询语义（NOT_PROCESSED / SUCCESS / FAILED / UNKNOWN）。
 */
class MemberOrderRpcServiceTest {

    private static final long MEMBER = 8001L;
    private static final LocalDate RIDE_DATE = LocalDate.of(2026, 12, 10);

    private OrderApi orderApi;
    private TicketBizService ticketBizService;
    private WalletTxService walletTxService;
    private MOperationRecordMapper recordMapper;
    private MPassengerMapper passengerMapper;
    private MemberOrderRpcService service;

    /** 幂等记录的内存替身：唯一键冲突按 MySQL 语义抛 DuplicateKeyException */
    private final Map<String, MOperationRecord> records = new HashMap<>();

    @BeforeEach
    void setUp() {
        orderApi = mock(OrderApi.class);
        ticketBizService = mock(TicketBizService.class);
        walletTxService = mock(WalletTxService.class);
        recordMapper = mock(MOperationRecordMapper.class);
        passengerMapper = mock(MPassengerMapper.class);

        when(recordMapper.selectOne(any(Wrapper.class))).thenAnswer(inv -> {
            MOperationRecord single = records.size() == 1 ? new ArrayList<>(records.values()).get(0) : null;
            return single == null ? null : copy(single);
        });
        when(recordMapper.insert(any(MOperationRecord.class))).thenAnswer(inv -> {
            MOperationRecord row = inv.getArgument(0);
            if (records.containsKey(row.getIdempotencyKey())) {
                throw new DuplicateKeyException("uk_idempotency_key");
            }
            row.setId((long) (records.size() + 1));
            records.put(row.getIdempotencyKey(), copy(row));
            return 1;
        });
        when(recordMapper.updateById(any(MOperationRecord.class))).thenAnswer(inv -> {
            MOperationRecord patch = inv.getArgument(0);
            records.values().stream()
                    .filter(r -> r.getId().equals(patch.getId()))
                    .findFirst()
                    .ifPresent(r -> {
                        r.setStatus(patch.getStatus());
                        r.setBizNo(patch.getBizNo());
                        r.setErrorCode(patch.getErrorCode());
                        r.setMessage(patch.getMessage());
                        r.setResultJson(patch.getResultJson());
                    });
            return 1;
        });

        service = new MemberOrderRpcService(orderApi, ticketBizService, walletTxService,
                recordMapper, passengerMapper, new MemberProperties());
    }

    @Test
    @DisplayName("下单成功：真实票价与期望一致才下单，幂等记录转成功")
    void createSucceedsWhenAmountMatches() {
        mockSeat(10, 553);
        mockPassengers(55L);
        OrderDTO created = order("TO2026121001", 0);
        created.setItems(null);
        when(orderApi.createOrder(any(OrderCreateCmd.class))).thenReturn(created);
        OrderDTO detail = order("TO2026121001", 0);
        detail.setItems(List.of(item(301L, 0, new BigDecimal("553.00"))));
        when(orderApi.detail(created.getId(), MEMBER)).thenReturn(detail);

        MemberOrderDTO view = service.create(createCmd("op-1", new BigDecimal("553.00")));

        assertEquals("TO2026121001", view.getOrderNo());
        assertEquals("待支付", view.getOrderStatusName());
        assertNotNull(view.getPayDeadline(), "待支付订单必须给支付截止时间");
        assertEquals("SUCCESS", service.queryOperationResult("op-1").getStatus());
    }

    @Test
    @DisplayName("同幂等键重复调用只下一次单，第二次直接回放")
    void createIsIdempotent() {
        mockSeat(10, 553);
        mockPassengers(55L);
        OrderDTO created = order("TO2026121001", 0);
        created.setItems(null);
        when(orderApi.createOrder(any(OrderCreateCmd.class))).thenReturn(created);
        OrderDTO detail = order("TO2026121001", 0);
        detail.setItems(List.of(item(301L, 0, new BigDecimal("553.00"))));
        when(orderApi.detail(created.getId(), MEMBER)).thenReturn(detail);

        MemberOrderDTO first = service.create(createCmd("op-2", new BigDecimal("553.00")));
        MemberOrderDTO second = service.create(createCmd("op-2", new BigDecimal("553.00")));

        verify(orderApi, times(1)).createOrder(any(OrderCreateCmd.class));
        assertEquals(first.getOrderNo(), second.getOrderNo());
    }

    @Test
    @DisplayName("期望金额与实时票价不一致：拒绝下单并记录失败")
    void createRejectsAmountMismatch() {
        mockSeat(10, 553);
        mockPassengers(55L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(createCmd("op-3", new BigDecimal("500.00"))));

        assertTrue(ex.getMessage().contains("票价已变化"));
        verify(orderApi, never()).createOrder(any(OrderCreateCmd.class));
        assertEquals("FAILED", service.queryOperationResult("op-3").getStatus());
    }

    @Test
    @DisplayName("余票不足：拒绝下单")
    void createRejectsSoldOut() {
        mockSeat(0, 553);
        mockPassengers(55L);

        assertThrows(BusinessException.class, () -> service.create(createCmd("op-4", new BigDecimal("553.00"))));
        verify(orderApi, never()).createOrder(any(OrderCreateCmd.class));
    }

    @Test
    @DisplayName("退票：明细非已支付状态拒绝执行")
    void refundRejectsNonPaidItem() {
        OrderDTO order = order("TO2026121002", 1);
        OrderItemDTO item = item(101L, 3, new BigDecimal("553.00"));
        order.setItems(List.of(item));
        when(orderApi.detail(9L, MEMBER)).thenReturn(order);

        OrderBizRefundCmd cmd = new OrderBizRefundCmd();
        cmd.setMemberId(MEMBER);
        cmd.setOrderId(9L);
        cmd.setItemIds(List.of(101L));
        cmd.setIdempotencyKey("op-5");

        BusinessException ex = assertThrows(BusinessException.class, () -> service.refund(cmd));
        assertEquals(ErrorCode.ITEM_NOT_REFUNDABLE.getCode(), ex.getCode());
        verify(orderApi, never()).applyRefund(any());
    }

    @Test
    @DisplayName("退票成功：申请 → 钱包入账 → 确认，记录批次号")
    void refundSucceeds() {
        OrderDTO order = order("TO2026121002", 1);
        order.setItems(List.of(item(101L, 1, new BigDecimal("553.00"))));
        when(orderApi.detail(9L, MEMBER)).thenReturn(order);
        when(orderApi.applyRefund(any())).thenReturn(batch("RB001", new BigDecimal("553.00")));
        when(walletTxService.creditIdempotent(anyLong(), any(), anyString(), anyString()))
                .thenReturn(new BigDecimal("1000.00"));

        OrderBizRefundCmd cmd = new OrderBizRefundCmd();
        cmd.setMemberId(MEMBER);
        cmd.setOrderId(9L);
        cmd.setItemIds(List.of(101L));
        cmd.setIdempotencyKey("op-6");

        assertEquals("RB001", service.refund(cmd).getBatchNo());
        verify(orderApi, times(1)).confirmRefund("RB001");
        assertEquals("SUCCESS", service.queryOperationResult("op-6").getStatus());
    }

    @Test
    @DisplayName("订单列表：订单域分页不带明细，按单回填并给出可退标记")
    void listEnrichesItemsAndRefundable() {
        OrderDTO pageRow = order("TO2026121003", 1);
        pageRow.setItems(null);
        when(orderApi.page(any())).thenReturn(PageResult.of(1, 1, 5, List.of(pageRow)));

        OrderDTO detailed = order("TO2026121003", 1);
        detailed.setItems(List.of(item(201L, 1, new BigDecimal("553.00"))));
        when(orderApi.detail(pageRow.getId(), MEMBER)).thenReturn(detailed);

        MemberOrderDTO view = service.list(MEMBER, List.of(1), 1, 5).getList().get(0);

        assertEquals(1, view.getItems().size());
        assertTrue(view.getItems().get(0).getRefundable());
        assertEquals(new BigDecimal("553.00"), view.getItems().get(0).getRefundAmount());
    }

    @Test
    @DisplayName("幂等键无记录：返回 NOT_PROCESSED，允许调用方用同键重试")
    void queryOperationResultNotFound() {
        assertEquals("NOT_PROCESSED", service.queryOperationResult("op-none").getStatus());
    }

    @Test
    @DisplayName("执行中记录：返回 UNKNOWN，不允许当成未处理重试")
    void queryOperationResultProcessing() {
        records.put("op-7", processingRow("op-7"));
        assertEquals("UNKNOWN", service.queryOperationResult("op-7").getStatus());
    }

    // ==================== 夹具 ====================

    private void mockSeat(int remaining, int price) {
        TicketDTO seat = new TicketDTO();
        seat.setSeatType(3);
        seat.setRemaining(remaining);
        seat.setPrice(BigDecimal.valueOf(price));
        when(ticketBizService.queryDetail(eq(RIDE_DATE), anyString(), anyString(), anyString()))
                .thenReturn(List.of(seat));
    }

    private void mockPassengers(Long... ids) {
        List<MPassenger> list = new ArrayList<>();
        for (Long id : ids) {
            MPassenger p = new MPassenger();
            p.setId(id);
            p.setMemberId(MEMBER);
            p.setName("张三");
            p.setIdCardNo("110101199001011234");
            p.setPassengerType(1);
            list.add(p);
        }
        when(passengerMapper.selectBatchIds(any())).thenReturn(list);
    }

    private OrderBizCreateCmd createCmd(String key, BigDecimal expectedAmount) {
        OrderBizCreateCmd cmd = new OrderBizCreateCmd();
        cmd.setMemberId(MEMBER);
        cmd.setRideDate(RIDE_DATE);
        cmd.setTrainCode("G1");
        cmd.setFromStation("VNP");
        cmd.setToStation("SHH");
        cmd.setSeatType(3);
        cmd.setPassengerIds(List.of(55L));
        cmd.setIdempotencyKey(key);
        cmd.setExpectedAmount(expectedAmount);
        return cmd;
    }

    private OrderDTO order(String orderNo, int status) {
        OrderDTO order = new OrderDTO();
        order.setId(9L);
        order.setOrderNo(orderNo);
        order.setMemberId(MEMBER);
        order.setOrderStatus(status);
        order.setRideDate(RIDE_DATE);
        order.setTrainCode("G1");
        order.setFromStation("VNP");
        order.setToStation("SHH");
        order.setFromName("北京南");
        order.setToName("上海虹桥");
        order.setTotalAmount(new BigDecimal("553.00"));
        order.setCreatedAt(LocalDateTime.now());
        order.setArrivalTime(LocalDateTime.now().plusDays(3));
        return order;
    }

    private OrderItemDTO item(Long id, int itemStatus, BigDecimal price) {
        OrderItemDTO item = new OrderItemDTO();
        item.setId(id);
        item.setPassengerId(55L);
        item.setPassengerName("张三");
        item.setTicketType(1);
        item.setSeatType(3);
        item.setCarriageNo(5);
        item.setSeatNo("12F");
        item.setPrice(price);
        item.setItemStatus(itemStatus);
        return item;
    }

    private RefundBatchDTO batch(String batchNo, BigDecimal amount) {
        RefundBatchDTO batch = new RefundBatchDTO();
        batch.setBatchNo(batchNo);
        batch.setOrderId(9L);
        batch.setOrderNo("TO2026121002");
        batch.setItemIds(List.of(101L));
        batch.setRefundAmount(amount);
        return batch;
    }

    private MOperationRecord processingRow(String key) {
        MOperationRecord row = new MOperationRecord();
        row.setId(99L);
        row.setIdempotencyKey(key);
        row.setOpType(1);
        row.setMemberId(MEMBER);
        row.setStatus(0);
        return row;
    }

    private static MOperationRecord copy(MOperationRecord src) {
        MOperationRecord copy = new MOperationRecord();
        copy.setId(src.getId());
        copy.setIdempotencyKey(src.getIdempotencyKey());
        copy.setOpType(src.getOpType());
        copy.setMemberId(src.getMemberId());
        copy.setStatus(src.getStatus());
        copy.setBizNo(src.getBizNo());
        copy.setErrorCode(src.getErrorCode());
        copy.setMessage(src.getMessage());
        copy.setResultJson(src.getResultJson());
        return copy;
    }
}
