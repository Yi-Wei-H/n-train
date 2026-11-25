package com.weiyi.agent.server.service.memory;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.AMemoryTaskOutbox;
import com.weiyi.agent.server.mapper.AMemoryTaskOutboxMapper;
import com.weiyi.common.core.util.JacksonUtil;
import com.weiyi.agent.server.mq.MemoryTaskEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 记忆任务 Outbox：笔记更新任务与触发它的那次落库同事务（不丢任务），dream 任务由定时扫描入队；
 * Relay 投递失败退避重试；消费幂等回写。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryTaskOutboxService {

    /** 投递最大尝试次数，超过置 FAILED（任务积压告警人工介入） */
    private static final int MAX_ATTEMPTS = 5;

    /** requestId 前缀：任务类型缩写 + 触发消息 id，与 task_type 组成唯一键，日志里一眼可辨 */
    private static final Map<String, String> REQUEST_PREFIX = Map.of(
            AgentConstants.MEMORY_TASK_NOTE_UPDATE, "N-",
            AgentConstants.MEMORY_TASK_NOTE_FORGET, "F-",
            AgentConstants.MEMORY_TASK_DREAM, "D-");

    private final AMemoryTaskOutboxMapper outboxMapper;

    /**
     * 入队：requestId = 任务前缀 + 消息 id，与 task_type 组成唯一键，同一轮消息的同种任务不重复入队。
     * 同一任务此前已最终失败则重新打开；未完成的或已完成的直接跳过。返回是否真正入队。
     * 并发重复只可能来自多实例同时扫描，那条路径没有外层事务，唯一键冲突按跳过处理。
     */
    public boolean enqueue(Long userId, Long conversationId, Long messageId, String taskType, Integer memoryEpoch) {
        return enqueue(userId, conversationId, messageId, taskType, memoryEpoch, false);
    }

    /**
     * dream 任务入队（定时扫描调用）。与一般入队的区别：已完成的同键任务也重新打开——
     * 一次 dream 可能没读完全部消息（整理位置只走到读到的地方），下次扫描按同一个最新消息 id 再次命中时，要能再执行一次。
     */
    public boolean enqueueDream(Long userId, Long conversationId, Long messageId, Integer memoryEpoch) {
        return enqueue(userId, conversationId, messageId, AgentConstants.MEMORY_TASK_DREAM, memoryEpoch, true);
    }

    /**
     * @param reopenDone 同键任务已完成时是否重新打开
     */
    private boolean enqueue(Long userId, Long conversationId, Long messageId, String taskType,
                            Integer memoryEpoch, boolean reopenDone) {
        String requestId = requestId(taskType, messageId);
        String payload = JacksonUtil.toJson(eventOf(null, userId, conversationId, messageId, taskType, memoryEpoch));
        AMemoryTaskOutbox existing = outboxMapper.selectOne(Wrappers.<AMemoryTaskOutbox>lambdaQuery()
                .eq(AMemoryTaskOutbox::getUserId, userId)
                .eq(AMemoryTaskOutbox::getRequestId, requestId)
                .eq(AMemoryTaskOutbox::getTaskType, taskType));
        if (existing != null) {
            boolean reopen = existing.getStatus() == AgentConstants.MEMORY_TASK_FAILED
                    || reopenDone && existing.getStatus() == AgentConstants.MEMORY_TASK_CONSUMED;
            // 状态带回读到的值作条件：多实例同时重开同一条时只有一方生效
            return reopen && outboxMapper.update(null,
                    Wrappers.<AMemoryTaskOutbox>lambdaUpdate()
                            .eq(AMemoryTaskOutbox::getId, existing.getId())
                            .eq(AMemoryTaskOutbox::getStatus, existing.getStatus())
                            .set(AMemoryTaskOutbox::getStatus, AgentConstants.MEMORY_TASK_PENDING)
                            .set(AMemoryTaskOutbox::getAttempts, 0)
                            .set(AMemoryTaskOutbox::getNextRetryAt, null)
                            .set(AMemoryTaskOutbox::getConversationId, conversationId)
                            .set(AMemoryTaskOutbox::getMemoryEpoch, memoryEpoch)
                            .set(AMemoryTaskOutbox::getPayload, payload)
                            .set(AMemoryTaskOutbox::getUpdatedAt, LocalDateTime.now())) > 0;
        }
        AMemoryTaskOutbox task = new AMemoryTaskOutbox();
        task.setUserId(userId);
        task.setConversationId(conversationId);
        task.setRequestId(requestId);
        task.setTaskType(taskType);
        task.setMemoryEpoch(memoryEpoch);
        task.setPayload(payload);
        task.setStatus(AgentConstants.MEMORY_TASK_PENDING);
        task.setAttempts(0);
        try {
            outboxMapper.insert(task);
            return true;
        } catch (DuplicateKeyException e) {
            log.info("[memory-outbox] 任务已在别处入队，跳过：userId={}, requestId={}", userId, requestId);
            return false;
        }
    }

    /** 扫描待投递任务（到期或未设置重试时间的优先，限量） */
    public List<AMemoryTaskOutbox> scanPending(int limit) {
        return outboxMapper.selectPage(new Page<>(1, limit),
                        Wrappers.<AMemoryTaskOutbox>lambdaQuery()
                                .eq(AMemoryTaskOutbox::getStatus, AgentConstants.MEMORY_TASK_PENDING)
                                .and(w -> w.isNull(AMemoryTaskOutbox::getNextRetryAt)
                                        .or().le(AMemoryTaskOutbox::getNextRetryAt, LocalDateTime.now()))
                                .orderByAsc(AMemoryTaskOutbox::getId))
                .getRecords();
    }

    /** 投递成功：PENDING → SENT（CAS；消费端可能已抢先置 CONSUMED，不能覆盖终态） */
    public void markSent(Long outboxId) {
        outboxMapper.update(null, Wrappers.<AMemoryTaskOutbox>lambdaUpdate()
                .eq(AMemoryTaskOutbox::getId, outboxId)
                .eq(AMemoryTaskOutbox::getStatus, AgentConstants.MEMORY_TASK_PENDING)
                .set(AMemoryTaskOutbox::getStatus, AgentConstants.MEMORY_TASK_SENT)
                .set(AMemoryTaskOutbox::getUpdatedAt, LocalDateTime.now()));
    }

    /** 投递失败：attempts+1 并退避，超限置 FAILED（CAS 于 PENDING，不把已消费的行重新拉回待投递） */
    public void markSendFailed(Long outboxId, String reason) {
        AMemoryTaskOutbox task = outboxMapper.selectById(outboxId);
        if (task == null || task.getStatus() != AgentConstants.MEMORY_TASK_PENDING) {
            return;
        }
        int attempts = task.getAttempts() + 1;
        boolean giveUp = attempts >= MAX_ATTEMPTS;
        // 退避：1min 起 ×2，封顶 30min
        long backoffMinutes = Math.min(30L, 1L << Math.min(attempts, 5));
        if (giveUp) {
            log.error("[memory-outbox] 任务 {} 投递 {} 次仍失败，置 FAILED：{}", outboxId, MAX_ATTEMPTS, reason);
        } else {
            log.warn("[memory-outbox] 任务 {} 投递失败（第 {} 次），{} 分钟后重试：{}",
                    outboxId, attempts, backoffMinutes, reason);
        }
        outboxMapper.update(null, Wrappers.<AMemoryTaskOutbox>lambdaUpdate()
                .eq(AMemoryTaskOutbox::getId, outboxId)
                .eq(AMemoryTaskOutbox::getStatus, AgentConstants.MEMORY_TASK_PENDING)
                .set(AMemoryTaskOutbox::getAttempts, attempts)
                .set(AMemoryTaskOutbox::getStatus, giveUp ? AgentConstants.MEMORY_TASK_FAILED : AgentConstants.MEMORY_TASK_PENDING)
                .set(AMemoryTaskOutbox::getNextRetryAt, giveUp ? null : LocalDateTime.now().plusMinutes(backoffMinutes))
                .set(AMemoryTaskOutbox::getUpdatedAt, LocalDateTime.now()));
    }

    /**
     * 消费前置检查：PENDING 与 SENT 都可消费——Relay 是「先发消息、后回写 SENT」，
     * 消费端可能先于状态回写收到消息，只认 SENT 会把这类消息当重复投递丢弃（任务永远停在 SENT）。
     * CONSUMED/FAILED 为终态，重复投递直接跳过。
     */
    public boolean isConsumable(Long outboxId) {
        AMemoryTaskOutbox task = outboxMapper.selectById(outboxId);
        return task != null && isOpen(task);
    }

    /** 消费完成：PENDING/SENT → CONSUMED（CAS，已终态跳过） */
    public void markConsumed(Long outboxId) {
        consume(outboxId, AgentConstants.MEMORY_TASK_CONSUMED, null);
    }

    /** 消费最终失败：PENDING/SENT → FAILED（broker 重投达上限后） */
    public void markFailed(Long outboxId, String reason) {
        consume(outboxId, AgentConstants.MEMORY_TASK_FAILED, reason);
    }

    private void consume(Long outboxId, int status, String reason) {
        int updated = outboxMapper.update(null, Wrappers.<AMemoryTaskOutbox>lambdaUpdate()
                .eq(AMemoryTaskOutbox::getId, outboxId)
                .in(AMemoryTaskOutbox::getStatus,
                        AgentConstants.MEMORY_TASK_PENDING, AgentConstants.MEMORY_TASK_SENT)
                .set(AMemoryTaskOutbox::getStatus, status)
                .set(AMemoryTaskOutbox::getUpdatedAt, LocalDateTime.now()));
        if (reason != null && updated > 0) {
            log.error("[memory-outbox] 任务 {} 消费最终失败：{}", outboxId, reason);
        }
    }

    private boolean isOpen(AMemoryTaskOutbox task) {
        return task.getStatus() == AgentConstants.MEMORY_TASK_PENDING
                || task.getStatus() == AgentConstants.MEMORY_TASK_SENT;
    }

    /** 组装投递事件（outboxId 由 Relay 补齐） */
    public MemoryTaskEvent eventOf(Long outboxId, Long userId, Long conversationId,
                                   Long messageId, String taskType, Integer memoryEpoch) {
        MemoryTaskEvent event = new MemoryTaskEvent();
        event.setOutboxId(outboxId);
        event.setRequestId(requestId(taskType, messageId));
        event.setUserId(userId);
        event.setConversationId(conversationId);
        event.setMessageId(messageId);
        event.setTaskType(taskType);
        event.setMemoryEpoch(memoryEpoch);
        return event;
    }

    private String requestId(String taskType, Long messageId) {
        return REQUEST_PREFIX.getOrDefault(taskType, "X-") + messageId;
    }
}
