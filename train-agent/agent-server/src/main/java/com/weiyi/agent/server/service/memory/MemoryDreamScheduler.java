package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.dto.ADreamCandidateDTO;
import com.weiyi.agent.server.mapper.AMessageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.TriggerContext;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

/**
 * dream 的唯一入口：按配置的扫描时间找出需要整理深记忆的账户，逐个入队 dream 任务；不提供显式触发。
 * 扫描时间不写死在注解里——每次排程都重新读取 dream-scan-cron，取上次完成时间（首次取当前时间）之后最近的一个时间点。
 * 候选账户由一条按账户聚合的查询给出：开关开启、dream 位置以后可分析的用户轮达到最少轮数、距上次 dream 成功不短于最小间隔。
 * 多实例同时扫描时靠 Outbox 唯一键去重，同一条任务只有一方入队成功。
 */
@Slf4j
@Component
public class MemoryDreamScheduler implements SmartLifecycle {

    private final TaskScheduler taskScheduler;
    private final AMessageMapper messageMapper;
    private final MemoryTaskOutboxService outboxService;
    private final AgentProperties agentProperties;

    private volatile ScheduledFuture<?> scheduled;
    private volatile boolean running;

    public MemoryDreamScheduler(TaskScheduler taskScheduler, AMessageMapper messageMapper,
                                MemoryTaskOutboxService outboxService, AgentProperties agentProperties) {
        this.taskScheduler = taskScheduler;
        this.messageMapper = messageMapper;
        this.outboxService = outboxService;
        this.agentProperties = agentProperties;
    }

    @Override
    public void start() {
        AgentProperties.Memory config = agentProperties.getMemory();
        // 扫描时间、每批读取条数不合法直接终止启动：否则 dream 永远不会执行，却没有任何报错
        CronExpression.parse(config.getDreamScanCron());
        if (config.getDreamBatchRounds() == null || config.getDreamBatchRounds() <= 0) {
            throw new IllegalStateException("ntrain.agent.memory.dream-batch-rounds 必须大于 0");
        }
        scheduled = taskScheduler.schedule(this::scanQuietly, this::nextExecution);
        running = true;
        log.info("[memory] dream 扫描已排程：cron={}", config.getDreamScanCron());
    }

    @Override
    public void stop() {
        ScheduledFuture<?> future = scheduled;
        if (future != null) {
            future.cancel(false);
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** 下一次扫描时间；cron 永远不会有下一次时返回 null（不再排程） */
    Instant nextExecution(TriggerContext context) {
        Instant basis = context.lastCompletion() == null ? context.getClock().instant() : context.lastCompletion();
        LocalDateTime next = CronExpression.parse(agentProperties.getMemory().getDreamScanCron())
                .next(LocalDateTime.ofInstant(basis, ZoneId.systemDefault()));
        return next == null ? null : next.atZone(ZoneId.systemDefault()).toInstant();
    }

    /** 扫描入口：异常只记日志。抛出去会让这次排程就此终止，之后的扫描再也不执行 */
    void scanQuietly() {
        try {
            scan();
        } catch (Exception e) {
            log.error("[memory] dream 扫描异常，本次放弃，下次按计划继续", e);
        }
    }

    void scan() {
        AgentProperties.Memory config = agentProperties.getMemory();
        if (!Boolean.TRUE.equals(config.getDreamEnabled())) {
            log.info("[memory] dream 已停用（dream-enabled=false），跳过扫描");
            return;
        }
        List<ADreamCandidateDTO> candidates = messageMapper.selectDreamCandidates(
                config.getDreamMinNewRounds(), config.getDreamMinIntervalHours());
        int enqueued = 0;
        for (ADreamCandidateDTO candidate : candidates) {
            try {
                if (outboxService.enqueueDream(candidate.getUserId(), candidate.getConversationId(),
                        candidate.getLastMessageId(), candidate.getMemoryEpoch())) {
                    enqueued++;
                }
            } catch (Exception e) {
                // 单个账户入队失败不影响其它账户；没入队的账户下次扫描仍会命中
                log.warn("[memory] dream 任务入队失败：userId={}, lastMessageId={}: {}",
                        candidate.getUserId(), candidate.getLastMessageId(), e.getMessage());
            }
        }
        log.info("[memory] dream 扫描完成：候选 {} 个账户，新入队 {} 个", candidates.size(), enqueued);
    }
}
