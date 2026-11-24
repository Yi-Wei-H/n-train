package com.weiyi.agent.server.mq;

import com.weiyi.agent.server.service.memory.MemoryTaskOutboxService;
import com.weiyi.common.core.util.JacksonUtil;
import com.weiyi.common.mq.core.TraceIdMqListener;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.common.message.MessageExt;

/**
 * 记忆任务消费模板（Outbox Relay 投递）：幂等检查、重试上限、消费回写在这里统一做，子类只负责执行任务。
 * 幂等：Outbox 行已是终态（重复投递）直接跳过；消费异常上抛触发 broker 重投，达到上限置 FAILED 放弃本批。
 * 任务本身按"位置"设计——重投时已整理过的消息不会再被读到，所以重复执行是安全的。
 */
@Slf4j
public abstract class MemoryTaskConsumer extends TraceIdMqListener {

    /** 消费重试上限：达到后 Outbox 置 FAILED，放弃本批 */
    private static final int MAX_RECONSUME = 3;

    private final MemoryTaskOutboxService outboxService;

    protected MemoryTaskConsumer(MemoryTaskOutboxService outboxService) {
        this.outboxService = outboxService;
    }

    /** 任务名，日志定位用 */
    protected abstract String name();

    /** 执行任务；异常原样上抛交 broker 重投 */
    protected abstract void execute(MemoryTaskEvent event);

    @Override
    protected void handle(MessageExt message) {
        MemoryTaskEvent event = JacksonUtil.fromJson(bodyOf(message), MemoryTaskEvent.class);
        if (!outboxService.isConsumable(event.getOutboxId())) {
            log.info("[mq] {}任务 {} 已终态，跳过重复投递", name(), event.getRequestId());
            return;
        }
        try {
            execute(event);
            outboxService.markConsumed(event.getOutboxId());
        } catch (Exception e) {
            if (message.getReconsumeTimes() >= MAX_RECONSUME) {
                log.warn("[mq] {}任务 {} 连续 {} 次失败，置 FAILED：outboxId={}",
                        name(), event.getRequestId(), MAX_RECONSUME, event.getOutboxId());
                outboxService.markFailed(event.getOutboxId(), e.getMessage());
                return;
            }
            throw e;
        }
    }
}
