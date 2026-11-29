package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.mapper.AMemoryNoteMapper;
import com.weiyi.agent.server.mapper.AMessageMapper;
import com.weiyi.agent.server.mapper.AUserMemoryDeepMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆任务的文档写入：任务作废不落库；没读到过记录走新建，读到过按版本覆写；影响行数为 0 即冲突；
 * dream 收尾只在纪元有效时前移；清空只动指定的那份文档。
 */
class MemoryDocumentServiceTest {

    private AMemoryNoteMapper noteMapper;
    private AUserMemoryDeepMapper deepMapper;
    private AMessageMapper messageMapper;
    private MemoryService memoryService;
    private MemoryDocumentService service;

    @BeforeEach
    void setUp() {
        noteMapper = mock(AMemoryNoteMapper.class);
        deepMapper = mock(AUserMemoryDeepMapper.class);
        messageMapper = mock(AMessageMapper.class);
        memoryService = mock(MemoryService.class);
        service = new MemoryDocumentService(noteMapper, deepMapper,
                messageMapper, mock(MemoryTaskOutboxService.class), memoryService, new AgentProperties());
        when(memoryService.taskAlive(7L, 3)).thenReturn(true);
    }

    @Test
    @DisplayName("dream 写入深记忆：任务纪元不一致或记忆已关闭不写入；没读到过记录走新建并记下模型，读到过按版本覆写")
    void saveDeepByTask() {
        when(memoryService.taskAlive(7L, 9)).thenReturn(false);
        assertEquals(MemoryWriteResult.TASK_INVALID, service.saveDeepByTask(7L, "# 确定的事", 9, 2, 55L));
        verify(deepMapper, never()).updateByVersion(anyLong(), any(), any(), any());

        when(deepMapper.insertIfAbsent(7L, "# 确定的事", 55L)).thenReturn(1);
        assertEquals(MemoryWriteResult.OK, service.saveDeepByTask(7L, "# 确定的事", 3, null, 55L));
        verify(deepMapper, never()).updateByVersion(anyLong(), any(), any(), any());

        when(deepMapper.updateByVersion(7L, "# 确定的事", 5, 55L)).thenReturn(1);
        assertEquals(MemoryWriteResult.OK, service.saveDeepByTask(7L, "# 确定的事", 3, 5, 55L));
        assertEquals(MemoryWriteResult.VERSION_CONFLICT, service.saveDeepByTask(7L, "# 确定的事", 3, 6, 55L));
    }

    @Test
    @DisplayName("dream 收尾：纪元有效才前移整理位置并记成功时间；失效则不动（关闭期间两个位置都不动）")
    void finishDream() {
        assertTrue(service.finishDream(7L, 900L, 3));
        verify(deepMapper).markDreamDone(7L, 900L);

        when(memoryService.taskAlive(7L, 2)).thenReturn(false);
        assertFalse(service.finishDream(7L, 900L, 2));
        verify(deepMapper, times(1)).markDreamDone(anyLong(), anyLong());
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

    @Test
    @DisplayName("清空深记忆：只重置深记忆的整理位置并递增纪元，记忆笔记不动")
    void clearDeepOnlyTouchesDeep() {
        when(messageMapper.selectLatestIdByUser(7L)).thenReturn(900L);

        service.clearDeep(7L);

        verify(deepMapper).resetForClear(7L, 900L);
        verify(noteMapper, never()).resetForClear(anyLong(), anyLong());
        verify(memoryService).bumpEpoch(7L);
    }

    @Test
    @DisplayName("清空记忆笔记：只重置笔记的整理位置并递增纪元，深记忆不动；没有消息时整理位置为 0")
    void clearNoteOnlyTouchesNote() {
        when(messageMapper.selectLatestIdByUser(7L)).thenReturn(null);

        service.clearNote(7L);

        verify(noteMapper).resetForClear(7L, 0L);
        verify(deepMapper, never()).resetForClear(anyLong(), anyLong());
        verify(memoryService).bumpEpoch(7L);
    }
}
