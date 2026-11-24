package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.prompt.PromptAssembler;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.AMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 笔记更新的素材拼装：轮次带时间、换会话有分隔、行首不用会被注入清洗替换的角色词；遗忘触发带上用户原话 */
class MemoryNoteUpdateServiceTest {

    private final PromptAssembler promptAssembler = new PromptAssembler();

    @Test
    @DisplayName("轮次素材：用户输入与回复各一行并带时间，行首不是裸角色词")
    void roundsRenderedWithTime() {
        AMessage round = new AMessage();
        round.setId(1L);
        round.setConversationId(10L);
        round.setRole(AgentConstants.MESSAGE_ROLE_USER);
        round.setUserContent("帮我查北京到上海的高铁");
        round.setReply("已为你查到 G1 次");
        round.setCreatedAt(LocalDateTime.of(2026, 11, 19, 21, 3));

        String text = MemoryNoteUpdateService.renderRounds(List.of(round));

        assertTrue(text.contains("[2026-11-19 21:03] 用户：帮我查北京到上海的高铁\n"));
        assertTrue(text.contains("[2026-11-19 21:03] 助手：已为你查到 G1 次\n"));
        assertFalse(text.lines().anyMatch(line -> line.startsWith("user:") || line.startsWith("assistant:")));
    }

    @Test
    @DisplayName("轮次素材：跨会话处插入分隔；执行结果行标明来源")
    void roundsAcrossConversations() {
        AMessage first = new AMessage();
        first.setId(1L);
        first.setConversationId(10L);
        first.setRole(AgentConstants.MESSAGE_ROLE_USER);
        first.setUserContent("第一段会话");
        AMessage result = new AMessage();
        result.setId(2L);
        result.setConversationId(11L);
        result.setRole(AgentConstants.MESSAGE_ROLE_ASSISTANT);
        result.setReply("购票成功");

        String text = MemoryNoteUpdateService.renderRounds(List.of(first, result));

        assertTrue(text.contains("—— 以上与以下分属两段会话 ——\n"));
        assertTrue(text.contains("助手（操作结果，系统写入）：购票成功"));
    }

    @Test
    @DisplayName("触发说明：常规更新不带原话；遗忘触发带上用户原话并套随机边界")
    void triggerNote() {
        AMessage trigger = new AMessage();
        trigger.setId(900L);
        trigger.setConversationId(10L);
        trigger.setRole(AgentConstants.MESSAGE_ROLE_USER);
        trigger.setUserContent("忘掉靠窗偏好");
        List<AMessage> messages = List.of(trigger);

        String regular = MemoryNoteUpdateService.triggerNote(
                AgentConstants.MEMORY_TASK_NOTE_UPDATE, 900L, messages, promptAssembler);
        assertTrue(regular.contains("常规更新"));
        assertFalse(regular.contains("忘掉靠窗偏好"));

        String forget = MemoryNoteUpdateService.triggerNote(
                AgentConstants.MEMORY_TASK_NOTE_FORGET, 900L, messages, promptAssembler);
        assertTrue(forget.contains("用户明确要求遗忘"));
        assertTrue(forget.contains("<data-boundary-"));
        assertTrue(forget.contains("忘掉靠窗偏好"));
    }

    @Test
    @DisplayName("触发说明：触发轮已不在本次读取范围内（更早的更新已覆盖）时不带原话")
    void forgetTriggerOutsideBatch() {
        String forget = MemoryNoteUpdateService.triggerNote(
                AgentConstants.MEMORY_TASK_NOTE_FORGET, 900L, List.of(), promptAssembler);

        assertTrue(forget.contains("用户明确要求遗忘"));
        assertFalse(forget.contains("用户原话"));
    }
}
