package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.prompt.PromptAssembler;
import com.weiyi.agent.server.ai.provider.LlmProviderRegistry;
import com.weiyi.agent.server.ai.provider.TokenUsage;
import com.weiyi.agent.server.ai.tool.MemoryNoteTools;
import com.weiyi.agent.server.ai.tool.MemoryToolContext;
import com.weiyi.agent.server.ai.tool.ToolLoopLimitAdvisor;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.PromptScene;
import com.weiyi.agent.server.constant.ToolConstants;
import com.weiyi.agent.server.entity.AMemoryNote;
import com.weiyi.agent.server.entity.AMessage;
import com.weiyi.agent.server.entity.AModel;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import com.weiyi.agent.server.service.NodeRegistry;
import com.weiyi.agent.server.service.conversation.AMessageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 记忆笔记更新：读笔记位置以后可分析的消息（跨会话），连同旧笔记与深记忆交给记忆 AI，
 * 由它用记忆笔记工具整篇覆写。模型没有写入则本次不落库、位置不动，留给下次；
 * 开关关闭或纪元不一致（用户已关闭或清空）直接放弃；调用异常上抛交 MQ 重投，旧笔记原样保留。
 * 记忆 AI 只挂记忆笔记工具，没有操作深记忆的工具——深记忆只是参考。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryNoteUpdateService {

    /**
     * 单次最多读取的消息数。正常触发时未整理的只有二十多轮，这个上限只防任务长期失败后积压过大、提示词超限；
     * 读不完的部分位置不会越过，留给之后的更新。
     */
    static final int MAX_READ_MESSAGES = 200;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final MemoryService memoryService;
    private final MemoryDocumentService documentService;
    private final MemoryTaskLock taskLock;
    private final MemoryTaskSupport taskSupport;
    private final AMessageService messageService;
    private final LlmProviderRegistry llmProviderRegistry;
    private final NodeRegistry nodeRegistry;
    private final PromptAssembler promptAssembler;
    private final MemoryNoteTools memoryNoteTools;
    private final AgentProperties agentProperties;

    /**
     * @param taskType MEMORY_NOTE_UPDATE 常规更新 / MEMORY_NOTE_FORGET 用户说"忘掉X"触发
     */
    public void update(Long userId, Long conversationId, Long messageId, String taskType, Integer memoryEpoch) {
        taskLock.runLocked(userId, () -> {
            doUpdate(userId, conversationId, messageId, taskType, memoryEpoch);
            return null;
        });
    }

    private void doUpdate(Long userId, Long conversationId, Long messageId, String taskType, Integer memoryEpoch) {
        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            log.info("[memory] 笔记更新任务纪元不一致或记忆已关闭，放弃：userId={}, epoch={}", userId, memoryEpoch);
            return;
        }
        AMemoryNote note = documentService.noteOf(userId);
        AUserMemoryDeep deep = documentService.deepOf(userId);
        List<AMessage> messages = messageService.memoryAllowedAfter(userId,
                note == null ? null : note.getNoteCoveredId(), MAX_READ_MESSAGES);
        if (messages.isEmpty()) {
            log.info("[memory] 笔记位置之后没有可分析的消息，跳过：userId={}", userId);
            return;
        }
        Long coveredTo = messages.get(messages.size() - 1).getId();

        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("currentDate", java.time.LocalDate.now().toString());
        vars.put("noteMaxLength", agentProperties.getMemory().getNoteMaxLength());
        vars.put("triggerNote", triggerNote(taskType, messageId, messages, promptAssembler));
        vars.put("oldNote", promptAssembler.wrap("memory", MemoryDocumentService.textOrNone(
                note == null ? null : note.getContent())));
        vars.put("deepMemory", promptAssembler.wrap("memory", MemoryDocumentService.textOrNone(
                deep == null ? null : deep.getContent())));
        vars.put("newRounds", promptAssembler.wrap("history", renderRounds(messages)));
        NodeRegistry.CompiledPrompt prompt = nodeRegistry.requirePromptByName(PromptScene.MEMORY_NOTE_UPDATE.key());
        String systemPrompt = promptAssembler.secureSystem(prompt.system().render(vars), false);
        String userPrompt = prompt.user().render(vars);

        MemoryToolContext ctx = new MemoryToolContext(userId, memoryEpoch, coveredTo);
        ctx.setNoteVersion(note == null ? null : note.getVersion());
        AModel model = taskSupport.noteModel();
        long start = System.currentTimeMillis();
        ChatResponse response;
        try {
            response = llmProviderRegistry.getChatClientWithoutSafeguard(model.getId()).prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .tools(memoryNoteTools)
                    .toolContext(Map.of(MemoryToolContext.KEY, ctx))
                    .advisors(new ToolLoopLimitAdvisor(ToolConstants.TOOL_LOOP_LIMIT))
                    .call()
                    .chatResponse();
            if (ctx.isToolFailed()) {
                // 工具遇到非预期异常时模型仍会正常收尾，这里不能当成功：交 MQ 重投
                throw new IllegalStateException("记忆工具写入失败");
            }
        } catch (Exception e) {
            log.warn("[memory] 笔记更新失败，保留旧笔记与整理位置：userId={}, messageId={}: {}",
                    userId, messageId, e.getMessage());
            taskSupport.recordUsage(userId, model.getId(), conversationId,
                    System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_FAIL, e.getMessage(), null);
            throw e;
        }
        taskSupport.recordUsage(userId, model.getId(), conversationId,
                System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_SUCCESS, null,
                TokenUsage.of(response == null ? null : response.getMetadata().getUsage()));
        log.info("[memory] 笔记更新结束：userId={}, 读取 {} 条消息, 写入={}, 笔记位置 {}",
                userId, messages.size(), ctx.isNoteWritten(), ctx.isNoteWritten() ? "-> " + coveredTo : "不动");
    }

    /** 触发说明：常规更新，或用户明确要求遗忘（带上原话并套随机边界，交给记忆 AI 处理） */
    static String triggerNote(String taskType, Long messageId, List<AMessage> messages,
                              PromptAssembler promptAssembler) {
        if (!AgentConstants.MEMORY_TASK_NOTE_FORGET.equals(taskType)) {
            return "常规更新：可分析的对话轮数已满，按日常标准整理新增轮次。";
        }
        String words = messages.stream()
                .filter(message -> messageId.equals(message.getId()))
                .map(AMessage::modelContent)
                .findFirst().orElse("");
        if (words == null || words.isBlank()) {
            return "用户明确要求遗忘某项内容。请按“遗忘类要求”处理新增对话轮次。";
        }
        return "用户明确要求遗忘某项内容。请按“遗忘类要求”处理，用户原话见下：\n"
                + promptAssembler.wrap("input", words);
    }

    /**
     * 把消息行拼成给记忆 AI 阅读的轮次素材：每条带记录时间，换会话处加分隔。
     * 行首不直接用 user/assistant 这类角色词，避免被注入清洗当成伪造的角色标记替换掉。
     */
    static String renderRounds(List<AMessage> messages) {
        StringBuilder sb = new StringBuilder();
        Long lastConversation = null;
        for (AMessage message : messages) {
            if (lastConversation != null && !lastConversation.equals(message.getConversationId())) {
                sb.append("—— 以上与以下分属两段会话 ——\n");
            }
            lastConversation = message.getConversationId();
            String at = message.getCreatedAt() == null ? "" : "[" + TIME.format(message.getCreatedAt()) + "] ";
            boolean userRound = AgentConstants.MESSAGE_ROLE_USER.equals(message.getRole());
            if (userRound) {
                sb.append(at).append("用户：").append(message.modelContent() == null ? "" : message.modelContent()).append('\n');
            }
            if (message.getReply() != null && !message.getReply().isBlank()) {
                sb.append(at).append(speaker(message.getRole())).append(message.getReply()).append('\n');
            }
        }
        return sb.toString();
    }

    private static String speaker(String role) {
        if (AgentConstants.MESSAGE_ROLE_USER.equals(role)) {
            return "助手：";
        }
        if (AgentConstants.MESSAGE_ROLE_ASSISTANT.equals(role)) {
            return "助手（操作结果，系统写入）：";
        }
        return "系统（会话标题）：";
    }
}
