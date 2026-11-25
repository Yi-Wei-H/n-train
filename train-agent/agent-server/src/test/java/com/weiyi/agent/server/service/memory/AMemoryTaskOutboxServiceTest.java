package com.weiyi.agent.server.service.memory;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.AMemoryTaskOutbox;
import com.weiyi.agent.server.mapper.AMemoryTaskOutboxMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Outbox 状态机：Relay 先发消息后回写 SENT，消费端可能先收到消息——
 * PENDING 与 SENT 都必须可消费，否则消息被当重复投递丢弃、任务永远停在 SENT。
 */
class AMemoryTaskOutboxServiceTest {

    private AMemoryTaskOutboxMapper outboxMapper;
    private MemoryTaskOutboxService outboxService;

    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, AMemoryTaskOutbox.class);
    }

    @BeforeEach
    void setUp() {
        outboxMapper = mock(AMemoryTaskOutboxMapper.class);
        outboxService = new MemoryTaskOutboxService(outboxMapper);
    }

    @Test
    @DisplayName("消费前置检查：PENDING（先于回写收到消息）与 SENT 都可消费")
    void testPendingAndSentConsumable() {
        when(outboxMapper.selectById(1L)).thenReturn(task(AgentConstants.MEMORY_TASK_PENDING));
        when(outboxMapper.selectById(2L)).thenReturn(task(AgentConstants.MEMORY_TASK_SENT));

        assertTrue(outboxService.isConsumable(1L), "先于状态回写到达的消息不能丢");
        assertTrue(outboxService.isConsumable(2L));
    }

    @Test
    @DisplayName("消费前置检查：终态与缺失任务不可消费")
    void testTerminalNotConsumable() {
        when(outboxMapper.selectById(3L)).thenReturn(task(AgentConstants.MEMORY_TASK_CONSUMED));
        when(outboxMapper.selectById(4L)).thenReturn(task(AgentConstants.MEMORY_TASK_FAILED));

        assertFalse(outboxService.isConsumable(3L));
        assertFalse(outboxService.isConsumable(4L));
        assertFalse(outboxService.isConsumable(99L));
    }

    @Test
    @DisplayName("消费完成：CAS 覆盖 PENDING/SENT，不误伤终态")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void testMarkConsumedCasOnOpenStates() {
        outboxService.markConsumed(7L);

        ArgumentCaptor<Wrapper<AMemoryTaskOutbox>> captor = ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(outboxMapper).update(any(), captor.capture());
        AbstractWrapper<AMemoryTaskOutbox, ?, ?> wrapper = (AbstractWrapper<AMemoryTaskOutbox, ?, ?>) captor.getValue();
        String sql = wrapper.getSqlSegment().toUpperCase();
        assertTrue(sql.contains("STATUS IN"), "仅开放状态可置终态：" + sql);
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AgentConstants.MEMORY_TASK_PENDING));
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AgentConstants.MEMORY_TASK_SENT));
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AgentConstants.MEMORY_TASK_CONSUMED));
    }

    @Test
    @DisplayName("入队：没有同键任务则插入，requestId 带任务前缀，携带入队时的纪元")
    void testEnqueueInserts() {
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(outboxMapper.insert(any(AMemoryTaskOutbox.class))).thenReturn(1);

        assertTrue(outboxService.enqueue(7L, 10L, 900L, AgentConstants.MEMORY_TASK_NOTE_UPDATE, 3));

        ArgumentCaptor<AMemoryTaskOutbox> captor = ArgumentCaptor.forClass(AMemoryTaskOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        AMemoryTaskOutbox saved = captor.getValue();
        assertEquals("N-900", saved.getRequestId());
        assertEquals(AgentConstants.MEMORY_TASK_NOTE_UPDATE, saved.getTaskType());
        assertEquals(3, saved.getMemoryEpoch());
        assertEquals(AgentConstants.MEMORY_TASK_PENDING, saved.getStatus());
        assertNotNull(saved.getPayload());
    }

    @Test
    @DisplayName("入队：同键任务未完成或已完成都跳过，不重复入队")
    void testEnqueueSkipsOpenAndConsumed() {
        AMemoryTaskOutbox open = task(AgentConstants.MEMORY_TASK_PENDING);
        open.setRequestId("D-900");
        when(outboxMapper.selectOne(any())).thenReturn(open);
        assertFalse(outboxService.enqueue(7L, 10L, 900L, AgentConstants.MEMORY_TASK_DREAM, 3));

        when(outboxMapper.selectOne(any())).thenReturn(task(AgentConstants.MEMORY_TASK_CONSUMED));
        assertFalse(outboxService.enqueue(7L, 10L, 900L, AgentConstants.MEMORY_TASK_DREAM, 3));

        verify(outboxMapper, never()).insert(any(AMemoryTaskOutbox.class));
    }

    @Test
    @DisplayName("入队：同键任务此前已最终失败则重新打开（dream 失败后窗口保持，等下次扫描重试）")
    void testEnqueueReopensFailed() {
        AMemoryTaskOutbox failed = task(AgentConstants.MEMORY_TASK_FAILED);
        failed.setId(55L);
        when(outboxMapper.selectOne(any())).thenReturn(failed);
        when(outboxMapper.update(any(), any(Wrapper.class))).thenReturn(1);

        assertTrue(outboxService.enqueue(7L, 10L, 900L, AgentConstants.MEMORY_TASK_DREAM, 4));

        verify(outboxMapper, never()).insert(any(AMemoryTaskOutbox.class));
        verify(outboxMapper).update(any(), any(Wrapper.class));
    }

    @Test
    @DisplayName("dream 入队：同键任务未完成则跳过，已完成则重新打开（上次可能没读完，剩余部分要能再执行）")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void testEnqueueDreamReopensConsumed() {
        when(outboxMapper.selectOne(any())).thenReturn(task(AgentConstants.MEMORY_TASK_PENDING));
        assertFalse(outboxService.enqueueDream(7L, 10L, 900L, 3));
        verify(outboxMapper, never()).update(any(), any(Wrapper.class));

        AMemoryTaskOutbox done = task(AgentConstants.MEMORY_TASK_CONSUMED);
        done.setId(66L);
        when(outboxMapper.selectOne(any())).thenReturn(done);
        when(outboxMapper.update(any(), any(Wrapper.class))).thenReturn(1);
        assertTrue(outboxService.enqueueDream(7L, 10L, 900L, 4));

        ArgumentCaptor<Wrapper<AMemoryTaskOutbox>> captor = ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(outboxMapper).update(any(), captor.capture());
        AbstractWrapper<AMemoryTaskOutbox, ?, ?> wrapper = (AbstractWrapper<AMemoryTaskOutbox, ?, ?>) captor.getValue();
        assertTrue(wrapper.getSqlSegment().toUpperCase().contains("STATUS ="), "重开时以读到的状态为条件：" + wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AgentConstants.MEMORY_TASK_CONSUMED));
        assertTrue(wrapper.getParamNameValuePairs().containsValue(AgentConstants.MEMORY_TASK_PENDING));
        verify(outboxMapper, never()).insert(any(AMemoryTaskOutbox.class));
    }

    @Test
    @DisplayName("入队：并发下唯一键冲突按跳过处理")
    void testEnqueueDuplicateKeySkipped() {
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(outboxMapper.insert(any(AMemoryTaskOutbox.class)))
                .thenThrow(new DuplicateKeyException("uk_memory_outbox"));

        assertFalse(outboxService.enqueue(7L, 10L, 900L, AgentConstants.MEMORY_TASK_NOTE_UPDATE, 3));
    }

    private AMemoryTaskOutbox task(int status) {
        AMemoryTaskOutbox task = new AMemoryTaskOutbox();
        task.setId(1L);
        task.setStatus(status);
        task.setAttempts(0);
        return task;
    }
}
