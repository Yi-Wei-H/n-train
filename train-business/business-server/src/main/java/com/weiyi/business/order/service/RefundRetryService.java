package com.weiyi.business.order.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.business.order.config.OrderProperties;
import com.weiyi.business.order.infra.entity.BOrderItem;
import com.weiyi.business.order.infra.entity.BRefundBatch;
import com.weiyi.business.order.infra.mapper.BOrderItemMapper;
import com.weiyi.business.order.infra.mapper.BRefundBatchMapper;
import com.weiyi.common.core.constant.StatusConsts;
import com.weiyi.common.mq.core.MqConst;
import com.weiyi.common.mq.core.MqSender;
import com.weiyi.common.mq.event.RefundRetryEvent;
import com.weiyi.member.api.api.MemberSweepApi;
import com.weiyi.member.api.dto.RefundCreditRetryCmd;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 退款重试驱动（退票异步受理执行侧，MQ 消费与扫描共用，见 doc/design/退票异步受理设计.md）：
 * 条件计数（retry_count，消费/扫描共享防并发双跑）→ member 幂等入账 → 本地幂等确认。
 * 入账失败按重试次数递增档位重投；计数穷尽先复核一次入账（防超时假阴性），仍未入账才置
 * 退款失败终态（批次 0→2、明细 3→5，明细可重新发起退票）。
 * 钱已入账但确认中断不置失败——由既有 RefundConfirmSweepJob（钱包流水锚点）补确认。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefundRetryService {

    private final BRefundBatchMapper refundBatchMapper;
    private final BOrderItemMapper itemMapper;
    private final OrderService orderService;
    private final MemberSweepApi memberSweepApi;
    private final MqSender mqSender;
    private final OrderProperties properties;

    /** 单批次重试驱动：消费端与扫描端统一入口 */
    public void retryBatch(String batchNo) {
        BRefundBatch batch = mustGetBatch(batchNo);
        if (batch == null) {
            return;
        }
        if (batch.getStatus() == null || batch.getStatus() != StatusConsts.REFUND_BATCH_PROCESSING) {
            log.info("[refund-retry] 批次已推进（确认/失败），跳过：batchNo={} status={}", batchNo, batch.getStatus());
            return;
        }
        // 条件计数：retry_count+1，与扫描共享同一计数；抢不到说明已被并发处理或已达上限
        int rows = refundBatchMapper.update(null, Wrappers.<BRefundBatch>lambdaUpdate()
                .eq(BRefundBatch::getId, batch.getId())
                .eq(BRefundBatch::getStatus, StatusConsts.REFUND_BATCH_PROCESSING)
                .lt(BRefundBatch::getRetryCount, properties.getRefundMaxRetry())
                .setSql("retry_count = retry_count + 1"));
        if (rows == 0) {
            log.info("[refund-retry] 计数未抢到（已并发处理或达上限），跳过：batchNo={} retryCount={}",
                    batchNo, batch.getRetryCount());
            return;
        }
        int attempt = (batch.getRetryCount() == null ? 0 : batch.getRetryCount()) + 1;
        try {
            memberSweepApi.retryRefundCredit(creditCmd(batch));
            log.info("[refund-retry] 入账成功：batchNo={} attempt={}", batchNo, attempt);
        } catch (Exception e) {
            log.warn("[refund-retry] 入账失败：batchNo={} attempt={} err={}", batchNo, attempt, e.getMessage());
            onCreditFail(batch, attempt);
            return;
        }
        // 钱已入账（含幂等命中）：确认中断由 RefundConfirmSweepJob（钱包流水锚点）补确认，不置失败
        try {
            orderService.confirmRefund(batchNo);
        } catch (Exception e) {
            log.warn("[refund-retry] 确认暂未完成，等待退款对账扫描补确认：batchNo={} err={}", batchNo, e.getMessage());
        }
    }

    /** 入账失败处理：未达上限延迟重投（档位随次数递增），达上限复核后置失败终态 */
    private void onCreditFail(BRefundBatch batch, int attempt) {
        if (attempt < properties.getRefundMaxRetry()) {
            int level = MqConst.delayLevelCovering(Duration.ofMinutes(5L * attempt));
            RefundRetryEvent event = new RefundRetryEvent();
            event.setBatchNo(batch.getBatchNo());
            mqSender.sendDelayQuietly(MqConst.TOPIC_REFUND_RETRY, null, batch.getBatchNo(), event, level);
            log.info("[refund-retry] 延迟重投：batchNo={} attempt={} level={}", batch.getBatchNo(), attempt, level);
            return;
        }
        // 复核一次幂等入账：RPC 超时等"结果不明"场景实际可能已入账，命中则继续确认而不是置失败
        try {
            memberSweepApi.retryRefundCredit(creditCmd(batch));
            orderService.confirmRefund(batch.getBatchNo());
            log.info("[refund-retry] 置失败前复核：入账实际已生效，已继续确认：batchNo={}", batch.getBatchNo());
        } catch (Exception e) {
            markBatchFailed(batch.getBatchNo());
        }
    }

    /**
     * 置退款失败终态：批次 0→2 + 该批次名下退款中明细 3→5（条件更新，与 confirm 竞争时自然跳过）；
     * 明细转退款失败后可重新发起退票（applyRefund 条件含 ITEM_REFUND_FAILED）。
     */
    public void markBatchFailed(String batchNo) {
        int rows = refundBatchMapper.update(null, Wrappers.<BRefundBatch>lambdaUpdate()
                .eq(BRefundBatch::getBatchNo, batchNo)
                .eq(BRefundBatch::getStatus, StatusConsts.REFUND_BATCH_PROCESSING)
                .set(BRefundBatch::getStatus, StatusConsts.REFUND_BATCH_FAILED));
        if (rows == 0) {
            log.info("[refund-retry] 批次状态已推进，跳过置失败：batchNo={}", batchNo);
            return;
        }
        int items = itemMapper.update(null, Wrappers.<BOrderItem>lambdaUpdate()
                .eq(BOrderItem::getRefundBatchNo, batchNo)
                .eq(BOrderItem::getItemStatus, StatusConsts.ITEM_REFUNDING)
                .set(BOrderItem::getItemStatus, StatusConsts.ITEM_REFUND_FAILED));
        log.warn("[refund-retry] 退款置失败终态：batchNo={} 明细 {} 张转退款失败，可重新发起退票", batchNo, items);
    }

    /**
     * 扫描兜底（train-task 10 分钟一轮）：status=0 超时批次重驱动（覆盖 MQ 发送失败/消费者挂/死信）；
     * 计数穷尽或超退款承诺边界的置失败终态。返回处理批次数。
     */
    public int sweepRefundStuck() {
        LocalDateTime stuckAfter = LocalDateTime.now().minus(properties.getRefundStuckAfter());
        LocalDateTime failAfter = LocalDateTime.now().minus(properties.getRefundFailAfter());
        List<BRefundBatch> due = refundBatchMapper.selectList(Wrappers.<BRefundBatch>lambdaQuery()
                .eq(BRefundBatch::getStatus, StatusConsts.REFUND_BATCH_PROCESSING)
                .lt(BRefundBatch::getCreatedAt, stuckAfter)
                .orderByAsc(BRefundBatch::getId)
                .last("LIMIT 200"));
        int handled = 0;
        for (BRefundBatch batch : due) {
            try {
                if ((batch.getRetryCount() != null && batch.getRetryCount() >= properties.getRefundMaxRetry())
                        || batch.getCreatedAt().isBefore(failAfter)) {
                    markBatchFailed(batch.getBatchNo());
                } else {
                    retryBatch(batch.getBatchNo());
                }
                handled++;
            } catch (Exception e) {
                log.warn("[refund-retry] 扫描单批次处理失败 batchNo={}: {}", batch.getBatchNo(), e.getMessage());
            }
        }
        if (handled > 0) {
            log.info("[refund-retry] 扫描处理卡住退款批次 {} 个", handled);
        }
        return handled;
    }

    private RefundCreditRetryCmd creditCmd(BRefundBatch batch) {
        RefundCreditRetryCmd cmd = new RefundCreditRetryCmd();
        cmd.setBatchNo(batch.getBatchNo());
        cmd.setMemberId(batch.getMemberId());
        cmd.setAmount(batch.getRefundAmount());
        return cmd;
    }

    private BRefundBatch mustGetBatch(String batchNo) {
        BRefundBatch batch = refundBatchMapper.selectOne(Wrappers.<BRefundBatch>lambdaQuery()
                .eq(BRefundBatch::getBatchNo, batchNo));
        if (batch == null) {
            log.warn("[refund-retry] 退款批次不存在：batchNo={}", batchNo);
        }
        return batch;
    }
}
