package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.prompt.PromptAssembler;
import com.weiyi.agent.server.ai.prompt.PromptTemplates;
import com.weiyi.agent.server.ai.provider.ChatTexts;
import com.weiyi.agent.server.ai.provider.LlmProviderRegistry;
import com.weiyi.agent.server.ai.provider.TokenUsage;
import com.weiyi.agent.server.ai.tool.DeepMemoryTools;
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
import com.weiyi.agent.server.service.conversation.AMessageService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * dream：把 dream 位置以后可分析的消息（跨会话）整理进深记忆，两阶段、分次调用。
 * 第一阶段只读新对话与最新的记忆笔记、不读旧深记忆，分批提炼出记忆点，各批结果合并；
 * 第二阶段结合提炼结果与旧深记忆重构，是深记忆的唯一写入者，也可以改写记忆笔记。
 * 正常结束才把 dream 位置前移并记下成功时间；异常上抛交 MQ 重投，位置不动，下次从同一处重读。
 * 开关关闭或纪元不一致（用户已关闭或清空）直接放弃。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryDreamService {

    /**
     * 单次 dream 第一阶段最多提炼的批数：限制单次任务的模型调用次数与耗时
     * （账户锁与 MQ 消费超时都是 15 分钟）。读不完的部分位置不会越过，留给之后的 dream。
     */
    static final int MAX_BATCHES = 5;

    private final MemoryService memoryService;
    private final MemoryDocumentService documentService;
    private final MemoryTaskLock taskLock;
    private final MemoryTaskSupport taskSupport;
    private final AMessageService messageService;
    private final LlmProviderRegistry llmProviderRegistry;
    private final PromptTemplates promptTemplates;
    private final PromptAssembler promptAssembler;
    private final MemoryNoteTools memoryNoteTools;
    private final DeepMemoryTools deepMemoryTools;
    private final AgentProperties agentProperties;

    /** 启动时校验每批读取条数：不合法直接终止启动，否则 dream 每次都在提炼入口失败，却要等定时扫描入队后才暴露 */
    @PostConstruct
    void validateBatchRounds() {
        checkBatchRounds(agentProperties.getMemory().getDreamBatchRounds());
    }

    static void checkBatchRounds(Integer batchRounds) {
        if (batchRounds == null || batchRounds <= 0) {
            throw new IllegalStateException("ntrain.agent.memory.dream-batch-rounds 必须大于 0");
        }
    }

    public void dream(Long userId, Long conversationId, Long messageId, Integer memoryEpoch) {
        taskLock.runLocked(userId, () -> {
            doDream(userId, conversationId, messageId, memoryEpoch);
            return null;
        });
    }

    private void doDream(Long userId, Long conversationId, Long messageId, Integer memoryEpoch) {
        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            log.info("[memory] dream 任务纪元不一致或记忆已关闭，放弃：userId={}, epoch={}", userId, memoryEpoch);
            return;
        }
        AUserMemoryDeep deep = documentService.deepOf(userId);
        AMemoryNote note = documentService.noteOf(userId);
        String deepText = MemoryDocumentService.textOrNone(deep == null ? null : deep.getContent());
        String noteText = MemoryDocumentService.textOrNone(note == null ? null : note.getContent());
        long from = deep == null || deep.getDreamCoveredId() == null ? 0L : deep.getDreamCoveredId();
        AModel model = taskSupport.dreamModel();

        DistillResult distilled = distillInBatches(from, agentProperties.getMemory().getDreamBatchRounds(), MAX_BATCHES,
                (cursor, limit) -> messageService.memoryAllowedAfter(userId, cursor, limit),
                (batch, batchInfo) -> distill(userId, conversationId, model, noteText, batch, batchInfo));
        if (distilled.coveredTo() == null) {
            log.info("[memory] dream 位置之后没有可分析的消息，跳过：userId={}, messageId={}", userId, messageId);
            return;
        }

        MemoryToolContext ctx = new MemoryToolContext(userId, memoryEpoch, null);
        ctx.setNoteVersion(note == null ? null : note.getVersion());
        ctx.setDeepVersion(deep == null ? null : deep.getVersion());
        ctx.setModelId(model.getId());
        restructure(userId, conversationId, model, ctx, distilled.text(), deepText, noteText);

        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            log.info("[memory] dream 期间记忆已关闭或清空，本次作废：userId={}", userId);
            return;
        }
        assertWritesSettled(ctx);
        documentService.finishDream(userId, distilled.coveredTo(), memoryEpoch);
        log.info("[memory] dream 结束：userId={}, 提炼 {} 批{}, 整理位置 {} -> {}, 写入：记忆笔记={}, 深记忆={}",
                userId, distilled.batches(), distilled.truncated() ? "（已达单次上限，剩余部分留给下次）" : "",
                from, distilled.coveredTo(), ctx.isNoteWritten(), ctx.isDeepWritten());
    }

    /**
     * 重构阶段收尾后的检查，不通过即抛出，整次 dream 按失败重投、整理位置不动：
     * 记忆工具出过非预期异常且没有恢复；或深记忆提交过却没有写入成功（内容被拒后模型放弃了）。
     * 模型一次都没提交过深记忆不算失败——是它判断这次不需要改深记忆。
     */
    static void assertWritesSettled(MemoryToolContext ctx) {
        if (ctx.isToolFailed()) {
            throw new IllegalStateException("记忆工具写入失败");
        }
        if (ctx.isDeepWriteAttempted() && !ctx.isDeepWritten()) {
            throw new IllegalStateException("深记忆未能写入");
        }
    }

    /** 第一阶段的产物：合并后的提炼文本、读到的最后一条消息 id、批数、是否因批数上限没有读完 */
    record DistillResult(String text, Long coveredTo, int batches, boolean truncated) {
    }

    /**
     * 第一阶段：从 from 之后按批读取并逐批提炼，各批结果合并。
     * 每批最多读 batchRounds 条可分析消息，不足一批即读完了；批数达到 maxBatches 时停住。
     * from 之后没有可分析消息时 coveredTo 为 null。
     *
     * @param reader    从某条消息 id 之后读一批
     * @param distiller 提炼一批消息，入参为这一批与批次说明
     */
    static DistillResult distillInBatches(long from, int batchRounds, int maxBatches,
                                          BiFunction<Long, Integer, List<AMessage>> reader,
                                          BiFunction<List<AMessage>, String, String> distiller) {
        if (batchRounds <= 0) {
            throw new IllegalArgumentException("dream 每批读取条数必须大于 0");
        }
        List<String> parts = new ArrayList<>();
        Long coveredTo = null;
        boolean truncated = false;
        for (int batch = 1; batch <= maxBatches; batch++) {
            List<AMessage> messages = reader.apply(coveredTo == null ? from : coveredTo, batchRounds);
            if (messages.isEmpty()) {
                break;
            }
            coveredTo = messages.get(messages.size() - 1).getId();
            boolean exhausted = messages.size() < batchRounds;
            parts.add(distiller.apply(messages, batchInfo(batch, exhausted)));
            if (exhausted) {
                break;
            }
            truncated = batch == maxBatches;
        }
        return new DistillResult(mergeDistillates(parts), coveredTo, parts.size(), truncated);
    }

    /** 多批时每批的说明：告诉记忆 AI 这是第几批、结果会与其它批次合并后再整理 */
    private static String batchInfo(int batch, boolean exhausted) {
        return batch == 1 && exhausted
                ? "本次新增对话不多，一批读完。"
                : "新增对话较多，分批提炼，这是第 " + batch + " 批。只提炼本批内容，各批结果会合并后再整理。";
    }

    /** 合并各批提炼结果：单批原样；多批各加批次标题后拼接，去重与整合留给重构阶段 */
    static String mergeDistillates(List<String> parts) {
        if (parts.size() <= 1) {
            return parts.isEmpty() ? "" : parts.get(0);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i) == null || parts.get(i).isBlank()) {
                continue;
            }
            sb.append("## 第 ").append(i + 1).append(" 批\n").append(parts.get(i).strip()).append("\n\n");
        }
        return sb.toString().strip();
    }

    /** 第一阶段的一批：新对话 + 最新的记忆笔记 → 记忆点。不挂工具，不读旧深记忆 */
    private String distill(Long userId, Long conversationId, AModel model, String noteText,
                           List<AMessage> batch, String batchInfo) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("currentDate", LocalDate.now().toString());
        vars.put("batchInfo", batchInfo);
        vars.put("memoryNote", promptAssembler.wrap("memory", noteText));
        vars.put("newRounds", promptAssembler.wrap("history", MemoryNoteUpdateService.renderRounds(batch)));
        String systemPrompt = promptAssembler.secureSystem(
                promptTemplates.system(PromptScene.MEMORY_DREAM_DISTILL).render(vars), false);
        String userPrompt = promptTemplates.user(PromptScene.MEMORY_DREAM_DISTILL).render(vars);
        return ChatTexts.text(call(userId, conversationId, model, systemPrompt, userPrompt, null, "提炼"));
    }

    /** 第二阶段：提炼结果 + 旧深记忆（+ 记忆笔记）→ 重构深记忆，按需改写记忆笔记。两个记忆工具都挂上 */
    private void restructure(Long userId, Long conversationId, AModel model, MemoryToolContext ctx,
                             String distillate, String deepText, String noteText) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("currentDate", LocalDate.now().toString());
        vars.put("distillate", promptAssembler.wrap("summary", distillate));
        vars.put("deepMemory", promptAssembler.wrap("memory", deepText));
        vars.put("memoryNote", promptAssembler.wrap("memory", noteText));
        vars.put("deepMaxLength", agentProperties.getMemory().getDeepMaxLength());
        vars.put("noteMaxLength", agentProperties.getMemory().getNoteMaxLength());
        String systemPrompt = promptAssembler.secureSystem(
                promptTemplates.system(PromptScene.MEMORY_DREAM_RESTRUCTURE).render(vars), false);
        String userPrompt = promptTemplates.user(PromptScene.MEMORY_DREAM_RESTRUCTURE).render(vars);
        call(userId, conversationId, model, systemPrompt, userPrompt, ctx, "重构", memoryNoteTools, deepMemoryTools);
    }

    /**
     * 一次模型调用与用量流水：ctx 为 null 时不挂工具（提炼阶段），否则挂上记忆工具与工具循环上限。
     * 调用异常记一条失败流水后原样上抛。
     */
    private ChatResponse call(Long userId, Long conversationId, AModel model, String systemPrompt,
                              String userPrompt, MemoryToolContext ctx, String stage, Object... tools) {
        long start = System.currentTimeMillis();
        ChatClient.ChatClientRequestSpec request = llmProviderRegistry.getChatClientWithoutSafeguard(model.getId())
                .prompt()
                .system(systemPrompt)
                .user(userPrompt);
        if (ctx != null) {
            request = request.tools(tools)
                    .toolContext(Map.of(MemoryToolContext.KEY, ctx))
                    .advisors(new ToolLoopLimitAdvisor(ToolConstants.TOOL_LOOP_LIMIT));
        }
        ChatResponse response;
        try {
            response = request.call().chatResponse();
        } catch (Exception e) {
            log.warn("[memory] dream {} 失败，整理位置不动：userId={}: {}", stage, userId, e.getMessage());
            taskSupport.recordUsage(userId, model.getId(), conversationId,
                    System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_FAIL, e.getMessage(), null);
            throw e;
        }
        taskSupport.recordUsage(userId, model.getId(), conversationId,
                System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_SUCCESS, null,
                TokenUsage.of(response == null ? null : response.getMetadata().getUsage()));
        return response;
    }
}
