package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.dto.ADreamCandidateDTO;
import com.weiyi.agent.server.mapper.AMessageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.support.SimpleTriggerContext;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** dream 定时扫描：启动时校验配置并排程，每次排程重新读取扫描时间；扫描按条件查候选账户并逐个入队 */
class MemoryDreamSchedulerTest {

    private AMessageMapper messageMapper;
    private MemoryTaskOutboxService outboxService;
    private TaskScheduler taskScheduler;
    private AgentProperties agentProperties;
    private MemoryDreamScheduler scheduler;

    @BeforeEach
    void setUp() {
        messageMapper = mock(AMessageMapper.class);
        outboxService = mock(MemoryTaskOutboxService.class);
        taskScheduler = mock(TaskScheduler.class);
        agentProperties = new AgentProperties();
        scheduler = new MemoryDreamScheduler(taskScheduler, messageMapper, outboxService, agentProperties);
    }

    @Test
    @DisplayName("排程：启动时排一次；扫描时间或每批条数不合法直接失败，不让 dream 静默不执行")
    void startSchedulesAfterValidating() {
        scheduler.start();
        verify(taskScheduler).schedule(any(Runnable.class), any(Trigger.class));
        assertTrue(scheduler.isRunning());

        scheduler.stop();
        assertFalse(scheduler.isRunning());
        verify(taskScheduler, never()).schedule(any(Runnable.class), any(Instant.class));

        agentProperties.getMemory().setDreamScanCron("not-a-cron");
        assertThrows(IllegalArgumentException.class, scheduler::start);

        agentProperties.getMemory().setDreamScanCron("0 0 3,15 * * ?");
        agentProperties.getMemory().setDreamBatchRounds(0);
        assertThrows(IllegalStateException.class, scheduler::start);
    }

    @Test
    @DisplayName("下一次扫描时间：首次以当前时间为基准，之后以上次完成时间为基准；每次排程重新读取配置")
    void nextExecutionFollowsCron() {
        ZoneId zone = ZoneId.systemDefault();
        Instant now = at(2026, 11, 25, 10, zone);

        Instant first = scheduler.nextExecution(new SimpleTriggerContext(Clock.fixed(now, zone)));
        assertEquals(at(2026, 11, 25, 15, zone), first);

        Instant done = at(2026, 11, 25, 15, zone).plusSeconds(4);
        Instant second = scheduler.nextExecution(new SimpleTriggerContext(first, first, done));
        assertEquals(at(2026, 11, 26, 3, zone), second);

        agentProperties.getMemory().setDreamScanCron("0 0 9 * * ?");
        Instant third = scheduler.nextExecution(new SimpleTriggerContext(first, first, done));
        assertEquals(at(2026, 11, 26, 9, zone), third);
    }

    @Test
    @DisplayName("扫描：dream 停用时不查库、不入队")
    void scanSkippedWhenDisabled() {
        agentProperties.getMemory().setDreamEnabled(false);

        scheduler.scan();

        verify(messageMapper, never()).selectDreamCandidates(anyInt(), anyInt());
        verify(outboxService, never()).enqueueDream(any(), any(), any(), any());
    }

    @Test
    @DisplayName("扫描：按配置的最少轮数与最小间隔查候选账户，逐个入队；已有任务的账户跳过")
    void scanEnqueuesCandidates() {
        agentProperties.getMemory().setDreamMinNewRounds(3);
        agentProperties.getMemory().setDreamMinIntervalHours(6);
        when(messageMapper.selectDreamCandidates(3, 6)).thenReturn(List.of(
                candidate(7L, 900L, 10L, 0), candidate(8L, 950L, 11L, 4)));
        when(outboxService.enqueueDream(7L, 10L, 900L, 0)).thenReturn(true);
        when(outboxService.enqueueDream(8L, 11L, 950L, 4)).thenReturn(false);

        scheduler.scan();

        verify(outboxService).enqueueDream(7L, 10L, 900L, 0);
        verify(outboxService).enqueueDream(8L, 11L, 950L, 4);
    }

    @Test
    @DisplayName("扫描：单个账户入队失败不影响其它账户；查询异常被吞掉，不终止之后的排程")
    void failuresIsolated() {
        when(messageMapper.selectDreamCandidates(anyInt(), anyInt()))
                .thenReturn(List.of(candidate(7L, 900L, 10L, 0), candidate(8L, 950L, 11L, 0)));
        when(outboxService.enqueueDream(eq(7L), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));
        when(outboxService.enqueueDream(eq(8L), any(), any(), any())).thenReturn(true);

        assertDoesNotThrow(scheduler::scan);
        verify(outboxService).enqueueDream(eq(8L), any(), any(), any());

        when(messageMapper.selectDreamCandidates(anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(scheduler::scanQuietly);
    }

    private Instant at(int year, int month, int day, int hour, ZoneId zone) {
        return ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant();
    }

    private ADreamCandidateDTO candidate(Long userId, Long lastMessageId, Long conversationId, Integer epoch) {
        ADreamCandidateDTO candidate = new ADreamCandidateDTO();
        candidate.setUserId(userId);
        candidate.setLastMessageId(lastMessageId);
        candidate.setConversationId(conversationId);
        candidate.setMemoryEpoch(epoch);
        return candidate;
    }
}
