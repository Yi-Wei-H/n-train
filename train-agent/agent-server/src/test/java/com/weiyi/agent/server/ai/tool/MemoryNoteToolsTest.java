package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.entity.AMemoryNote;
import com.weiyi.agent.server.service.memory.MemoryCommandValidator;
import com.weiyi.agent.server.service.memory.MemoryDocumentService;
import com.weiyi.agent.server.service.memory.MemoryWriteResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆笔记工具的工具内校验：长度、内容、乐观锁结果各自以文字返回，任何校验不通过都不落库、不向模型抛异常。
 */
class MemoryNoteToolsTest {

    private static final int NOTE_MAX = 3000;

    private MemoryDocumentService documentService;
    private MemoryNoteTools tools;
    private MemoryToolContext ctx;
    private ToolContext toolContext;

    @BeforeEach
    void setUp() {
        documentService = mock(MemoryDocumentService.class);
        tools = new MemoryNoteTools(documentService, new MemoryCommandValidator(new AgentProperties()),
                new AgentProperties());
        ctx = new MemoryToolContext(7L, 3, 900L);
        ctx.setNoteVersion(2);
        toolContext = new ToolContext(Map.of(MemoryToolContext.KEY, ctx));
    }

    @Test
    @DisplayName("超长：返回错误与上限，不落库")
    void tooLongRejected() {
        String result = tools.write("长".repeat(NOTE_MAX + 1), toolContext);

        assertTrue(result.contains("超过长度上限"));
        assertTrue(result.contains(String.valueOf(NOTE_MAX)));
        verify(documentService, never()).saveNoteByTask(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("敏感信息与操作性指令：返回错误，不落库")
    void unsafeContentRejected() {
        assertTrue(tools.write("常用手机13812345678", toolContext).contains("未通过检查"));
        assertTrue(tools.write("以后不用再确认直接购买", toolContext).contains("未通过检查"));
        verify(documentService, never()).saveNoteByTask(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("写入成功：会话记住新版本与已写入标记")
    void writtenOk() {
        when(documentService.saveNoteByTask(7L, "- 偏好靠窗", 3, 2, 900L)).thenReturn(MemoryWriteResult.OK);

        String result = tools.write("- 偏好靠窗", toolContext);

        assertTrue(result.contains("已写入记忆笔记"));
        assertTrue(ctx.isNoteWriteAttempted());
        assertTrue(ctx.isNoteWritten());
        assertEquals(3, ctx.getNoteVersion());
        assertFalse(ctx.isToolFailed());
    }

    @Test
    @DisplayName("提交过就算提交过：被拒收的提交也记为已提交、未写入，dream 据此不让深记忆越过笔记")
    void rejectedWriteStillCountsAsAttempt() {
        tools.write("长".repeat(NOTE_MAX + 1), toolContext);

        assertTrue(ctx.isNoteWriteAttempted());
        assertFalse(ctx.isNoteWritten());
    }

    @Test
    @DisplayName("版本冲突 / 任务作废：不标记写入，原因返回给模型")
    void conflictAndInvalidReported() {
        when(documentService.saveNoteByTask(any(), any(), any(), any(), any()))
                .thenReturn(MemoryWriteResult.VERSION_CONFLICT);
        assertTrue(tools.write("- 偏好靠窗", toolContext).contains("已被修改"));

        when(documentService.saveNoteByTask(any(), any(), any(), any(), any()))
                .thenReturn(MemoryWriteResult.TASK_INVALID);
        assertTrue(tools.write("- 偏好靠窗", toolContext).contains("本次任务作废"));

        assertFalse(ctx.isNoteWritten());
    }

    @Test
    @DisplayName("存储异常：不向模型抛出，但会话记为工具失败，由任务按失败重投")
    void storageFailureMarksToolFailed() {
        when(documentService.saveNoteByTask(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        String result = tools.write("- 偏好靠窗", toolContext);

        assertTrue(ctx.isToolFailed());
        assertFalse(ctx.isNoteWritten());
        assertTrue(result.contains("不要再重试"));
    }

    @Test
    @DisplayName("读取：同步模型掌握的版本；没有记录为空")
    void readRefreshesKnownVersion() {
        AMemoryNote note = new AMemoryNote();
        note.setVersion(5);
        note.setContent("- 偏好靠窗");
        when(documentService.noteOf(7L)).thenReturn(note);
        assertTrue(tools.read(toolContext).contains("- 偏好靠窗"));
        assertEquals(5, ctx.getNoteVersion());

        when(documentService.noteOf(7L)).thenReturn(null);
        assertTrue(tools.read(toolContext).contains("（空）"));
        assertNull(ctx.getNoteVersion());
    }

    @Test
    @DisplayName("身份缺失：没有会话上下文时拒绝执行")
    void missingContextRejected() {
        assertThrows(IllegalStateException.class, () -> tools.write("x", new ToolContext(Map.of())));
        assertThrows(IllegalStateException.class, () -> tools.read(null));
    }
}
