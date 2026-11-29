package com.weiyi.business.order.mq;

import com.weiyi.common.core.util.JacksonUtil;
import com.weiyi.common.mq.core.MqConst;
import com.weiyi.common.mq.core.TraceIdMqListener;
import com.weiyi.common.mq.event.RefundRetryEvent;
import com.weiyi.business.order.service.RefundRetryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * 退款批次执行驱动消费者：受理投递与失败延迟重投都由本消费者执行——
 * 条件计数 → member 幂等入账 → 本地幂等确认；失败重投/置失败逻辑收敛在 RefundRetryService。
 * 消息丢失/消费失败由 train-task RefundStuckSweepJob（10 分钟一轮）兜底扫描覆盖。
 * 消费 MessageExt 以便基类从用户属性恢复受理线程的 traceId。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(topic = MqConst.TOPIC_REFUND_RETRY,
        consumerGroup = MqConst.GROUP_REFUND_RETRY)
public class RefundRetryConsumer extends TraceIdMqListener {

    private final RefundRetryService refundRetryService;

    @Override
    protected void handle(MessageExt message) {
        RefundRetryEvent event = JacksonUtil.fromJson(bodyOf(message), RefundRetryEvent.class);
        refundRetryService.retryBatch(event.getBatchNo());
    }
}
