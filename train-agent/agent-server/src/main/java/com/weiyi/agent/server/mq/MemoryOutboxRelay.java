package com.weiyi.agent.server.mq;

import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.AgentMqConst;
import com.weiyi.agent.server.entity.AMemoryTaskOutbox;
import com.weiyi.agent.server.service.memory.MemoryTaskOutboxService;
import com.weiyi.common.core.trace.TraceIdSupport;
import com.weiyi.common.mq.core.MqSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 记忆任务 Outbox Relay：定时扫描 PENDING 投递 MQ，成功置 SENT，失败退避重试（不吞异常）。
 * 与消息落库同事务写入的 Outbox 保证任务不丢；进程重启后未投递任务继续投递。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryOutboxRelay {

    /** 单批投递上限 */
    private static final int BATCH_LIMIT = 50;

    private final MemoryTaskOutboxService outboxService;
    private final MqSender mqSender;

    @Scheduled(fixedDelay = 1000 * 60 * 3)
    public void relay() {
        // 这里的定时任务没有追踪标记
        TraceIdSupport.bind(TraceIdSupport.generate());
        log.info("定时处理记忆笔记任务开始");
        List<AMemoryTaskOutbox> pending = outboxService.scanPending(BATCH_LIMIT);
        for (AMemoryTaskOutbox task : pending) {
            Long messageId = parseMessageId(task.getRequestId());
            try {
                // 不用 sendQuietly：投递异常必须感知并退避，静默吞掉会丢任务。
                // 任务类型不认识也走这里：按投递失败退避，超限置 FAILED，不会静默丢弃
                mqSender.send(topicOf(task.getTaskType()), null, task.getRequestId(), outboxService.eventOf(
                        task.getId(), task.getUserId(), task.getConversationId(),
                        messageId, task.getTaskType(), task.getMemoryEpoch()));
                outboxService.markSent(task.getId());
            } catch (Exception e) {
                outboxService.markSendFailed(task.getId(), e.getMessage());
            }
        }
        log.info("定时处理记忆笔记任务结束");
    }

    /** 任务类型 → 主题；记忆笔记的两种触发（常规更新、用户要求遗忘）走同一主题 */
    static String topicOf(String taskType) {
        return switch (taskType) {
            case AgentConstants.MEMORY_TASK_NOTE_UPDATE, AgentConstants.MEMORY_TASK_NOTE_FORGET ->
                    AgentMqConst.TOPIC_MEMORY_NOTE_UPDATE;
            case AgentConstants.MEMORY_TASK_DREAM -> AgentMqConst.TOPIC_MEMORY_DREAM;
            default -> throw new IllegalArgumentException("未知的记忆任务类型：" + taskType);
        };
    }

    /** requestId 还原消息 id（前缀 + 消息 id，取第一个连字符之后） */
    private Long parseMessageId(String requestId) {
        return Long.valueOf(requestId.substring(requestId.indexOf('-') + 1));
    }
}
