package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 问自己的记忆（"你记得我什么"）：记忆开启时不再原文直出，交给 chat 分支作答；
 * 记忆关闭时固定文案说明没有在使用记忆。
 */
class MemoryCommandServiceTest {

    private MemoryService memoryService;
    private MemoryDocumentService documentService;
    private MemoryCommandService service;

    @BeforeEach
    void setUp() {
        memoryService = mock(MemoryService.class);
        documentService = mock(MemoryDocumentService.class);
        AgentProperties properties = new AgentProperties();
        service = new MemoryCommandService(memoryService, documentService,
                new MemoryCommandValidator(properties), properties);
    }

    @Test
    @DisplayName("识别：问自己记住了什么算记忆提问，业务输入与空输入不算")
    void recognizeMemoryQuery() {
        assertTrue(service.isMemoryQuery("你记得我什么？"));
        assertTrue(service.isMemoryQuery("  你现在还记得我些什么 "));
        assertTrue(service.isMemoryQuery("你了解我的偏好吗"));

        assertFalse(service.isMemoryQuery("帮我查明天的车"));
        assertFalse(service.isMemoryQuery("我记得你要靠窗"));
        assertFalse(service.isMemoryQuery(null));
    }

    @Test
    @DisplayName("记忆开启：不走固定文案，返回 empty 交给 chat 分支作答")
    void enabledGoesToChat() {
        when(memoryService.enabled(7L)).thenReturn(true);

        assertTrue(service.tryExecute(7L, "你记得我什么？").isEmpty());
        verify(documentService, never()).documentsOf(any());
    }

    @Test
    @DisplayName("记忆关闭：固定文案说明没有在使用记忆，不读文档")
    void disabledRepliesWithFixedText() {
        when(memoryService.enabled(7L)).thenReturn(false);

        Optional<MemoryCommandService.Reply> reply = service.tryExecute(7L, "你记得我什么？");

        assertTrue(reply.isPresent());
        assertTrue(reply.get().text().contains("长期记忆当前是关闭的"));
        assertFalse(reply.get().forget());
        verify(documentService, never()).documentsOf(any());
    }
}
