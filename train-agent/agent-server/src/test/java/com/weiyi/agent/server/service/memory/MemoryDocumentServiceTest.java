package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.mapper.AMemoryNoteMapper;
import com.weiyi.agent.server.mapper.AMessageMapper;
import com.weiyi.agent.server.mapper.AUserMemoryDeepMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 记忆任务的笔记写入：任务作废不落库；没读到过记录走新建，读到过按版本覆写；影响行数为 0 即冲突 */
class MemoryDocumentServiceTest {

    private AMemoryNoteMapper noteMapper;
    private MemoryService memoryService;
    private MemoryDocumentService service;

    @BeforeEach
    void setUp() {
        noteMapper = mock(AMemoryNoteMapper.class);
        memoryService = mock(MemoryService.class);
        service = new MemoryDocumentService(noteMapper, mock(AUserMemoryDeepMapper.class),
                mock(AMessageMapper.class), mock(MemoryTaskOutboxService.class), memoryService,
                new MemoryCommandValidator(new AgentProperties()), new AgentProperties());
        when(memoryService.taskAlive(7L, 3)).thenReturn(true);
    }

    @Test
    @DisplayName("任务纪元不一致或记忆已关闭：不写入")
    void invalidTaskWritesNothing() {
        when(memoryService.taskAlive(7L, 9)).thenReturn(false);

        assertEquals(MemoryWriteResult.TASK_INVALID, service.saveNoteByTask(7L, "- x", 9, 2, 900L));
        verify(noteMapper, never()).insertIfAbsent(anyLong(), any(), any());
        verify(noteMapper, never()).updateByVersion(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("没读到过记录（版本为空）：走新建，带上整理位置")
    void insertWhenNothingRead() {
        when(noteMapper.insertIfAbsent(7L, "- x", 900L)).thenReturn(1);

        assertEquals(MemoryWriteResult.OK, service.saveNoteByTask(7L, "- x", 3, null, 900L));
        verify(noteMapper, never()).updateByVersion(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("读到过记录：按版本覆写，dream 不带整理位置")
    void updateByKnownVersion() {
        when(noteMapper.updateByVersion(7L, "- x", 5, null)).thenReturn(1);
        assertEquals(MemoryWriteResult.OK, service.saveNoteByTask(7L, "- x", 3, 5, null));

        when(noteMapper.updateByVersion(7L, "- y", 5, null)).thenReturn(0);
        assertEquals(MemoryWriteResult.VERSION_CONFLICT, service.saveNoteByTask(7L, "- y", 3, 5, null));
        verify(noteMapper, never()).insertIfAbsent(anyLong(), any(), any());
    }

    @Test
    @DisplayName("新建时记录已存在：按冲突处理，不覆盖")
    void insertConflict() {
        when(noteMapper.insertIfAbsent(7L, "- x", 900L)).thenReturn(0);

        assertEquals(MemoryWriteResult.VERSION_CONFLICT, service.saveNoteByTask(7L, "- x", 3, null, 900L));
    }
}
