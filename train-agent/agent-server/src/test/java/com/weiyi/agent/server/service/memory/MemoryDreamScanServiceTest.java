package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.dto.ADreamCandidateDTO;
import com.weiyi.agent.server.mapper.AMessageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** dream 定时扫描：dream 停用时跳过；按条件查候选账户并逐个入队，单个账户失败不影响其它账户 */
class MemoryDreamScanServiceTest {

    private AMessageMapper messageMapper;
    private MemoryTaskOutboxService outboxService;
    private AgentProperties agentProperties;
    private MemoryDreamScanService scanService;

    @BeforeEach
    void setUp() {
        messageMapper = mock(AMessageMapper.class);
        outboxService = mock(MemoryTaskOutboxService.class);
        agentProperties = new AgentProperties();
        scanService = new MemoryDreamScanService(messageMapper, outboxService, agentProperties);
    }

    @Test
    @DisplayName("扫描：dream 停用时不查库、不入队")
    void scanSkippedWhenDisabled() {
        agentProperties.getMemory().setDreamEnabled(false);

        assertEquals(0, scanService.scan());

        verify(messageMapper, never()).selectDreamCandidates(anyInt(), anyInt());
        verify(outboxService, never()).enqueueDream(any(), any(), any(), any());
    }

    @Test
    @DisplayName("扫描：按配置的最少轮数与最小间隔查候选账户，逐个入队，返回新入队数；已有任务的账户跳过")
    void scanEnqueuesCandidates() {
        agentProperties.getMemory().setDreamMinNewRounds(3);
        agentProperties.getMemory().setDreamMinIntervalHours(6);
        when(messageMapper.selectDreamCandidates(3, 6)).thenReturn(List.of(
                candidate(7L, 900L, 10L, 0), candidate(8L, 950L, 11L, 4)));
        when(outboxService.enqueueDream(7L, 10L, 900L, 0)).thenReturn(true);
        when(outboxService.enqueueDream(8L, 11L, 950L, 4)).thenReturn(false);

        assertEquals(1, scanService.scan());

        verify(outboxService).enqueueDream(7L, 10L, 900L, 0);
        verify(outboxService).enqueueDream(8L, 11L, 950L, 4);
    }

    @Test
    @DisplayName("扫描：单个账户入队失败不影响其它账户；候选查询异常原样上抛，由定时任务记日志")
    void failuresIsolated() {
        when(messageMapper.selectDreamCandidates(anyInt(), anyInt()))
                .thenReturn(List.of(candidate(7L, 900L, 10L, 0), candidate(8L, 950L, 11L, 0)));
        when(outboxService.enqueueDream(eq(7L), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));
        when(outboxService.enqueueDream(eq(8L), any(), any(), any())).thenReturn(true);

        assertDoesNotThrow(() -> assertEquals(1, scanService.scan()));
        verify(outboxService).enqueueDream(eq(8L), any(), any(), any());

        when(messageMapper.selectDreamCandidates(anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("db down"));
        assertThrows(IllegalStateException.class, scanService::scan);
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
