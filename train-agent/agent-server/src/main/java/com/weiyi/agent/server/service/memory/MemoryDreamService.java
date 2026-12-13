package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.prompt.PromptAssembler;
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
import com.weiyi.agent.server.service.NodeRegistry;
import com.weiyi.agent.server.service.conversation.AMessageService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * dream：把 dream 位置以后可分析的消息（跨会话）整理进深记忆，两阶段、分次调用。
 * 第一阶段只读新对话与最新的记忆笔记、不读旧深记忆，读批按位置顺序、各批并行提炼出记忆点，结果按批次顺序合并；
 * 第二阶段结合提炼结果与旧深记忆重构，是深记忆的唯一写入者，也可以改写记忆笔记。
 * 模型调用失败重试 dream-call-retries 次后按降级处理：单批不产出（占位文本）或本次不更新深记忆，dream 位置照常前移
 * ——记忆是低价值数据，漏一次整理可由后续对话弥补；读库、落库等任务级异常仍上抛交 MQ 重投，位置不动。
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

    /** 一批提炼重试后仍失败时的占位文本：随其它批次一起交给重构阶段，让它知道该批没有产出 */
    static final String BATCH_FAILED_TEXT = "本批次提炼失败";

    private final MemoryService memoryService;
    private final MemoryDocumentService documentService;
    private final MemoryTaskLock taskLock;
    private final MemoryTaskSupport taskSupport;
    private final AMessageService messageService;
    private final LlmProviderRegistry llmProviderRegistry;
    private final NodeRegistry nodeRegistry;
    private final PromptAssembler promptAssembler;
    private final MemoryNoteTools memoryNoteTools;
    private final DeepMemoryTools deepMemoryTools;
    private final AgentProperties agentProperties;
    private final ThreadPoolTaskExecutor dreamDistillExecutor;

    /** 启动时校验每批读取条数与调用重试次数：不合法直接终止启动，否则 dream 每次都在入口失败，却要等定时扫描入队后才暴露 */
    @PostConstruct
    void validateConfig() {
        checkBatchRounds(agentProperties.getMemory().getDreamBatchRounds());
        checkCallRetries(agentProperties.getMemory().getDreamCallRetries());
    }

    static void checkBatchRounds(Integer batchRounds) {
        if (batchRounds == null || batchRounds <= 0) {
            throw new IllegalStateException("ntrain.agent.memory.dream-batch-rounds 必须大于 0");
        }
    }

    static void checkCallRetries(Integer retries) {
        if (retries == null || retries < 0) {
            throw new IllegalStateException("ntrain.agent.memory.dream-call-retries 不能小于 0");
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
                dreamDistillExecutor,
                (cursor, limit) -> messageService.memoryAllowedAfter(userId, cursor, limit),
                (batch, batchInfo) -> distillBatch(userId, conversationId, model, noteText, batch, batchInfo));
        if (distilled.coveredTo() == null) {
            log.info("[memory] dream 位置之后没有可分析的消息，跳过：userId={}, messageId={}", userId, messageId);
            return;
        }

        MemoryToolContext ctx = new MemoryToolContext(userId, memoryEpoch, null);
        ctx.setNoteVersion(note == null ? null : note.getVersion());
        ctx.setDeepVersion(deep == null ? null : deep.getVersion());
        ctx.setModelId(model.getId());
        boolean restructured = restructure(userId, conversationId, model, ctx, distilled.text(), deepText, noteText);

        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            log.info("[memory] dream 期间记忆已关闭或清空，本次作废：userId={}", userId);
            return;
        }
        if (restructured) {
            assertWritesSettled(ctx);
        } else {
            log.warn("[memory] dream 重构重试后仍失败，本次不更新深记忆，整理位置照常前移：userId={}, {} -> {}",
                    userId, from, distilled.coveredTo());
        }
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
     * 第一阶段：从 from 之后按批读取，各批并行提炼，结果按批次顺序合并。
     * 下一批的游标来自上一批读到的最后一条，读批只能顺序进行；各批的提炼互不依赖，交给 executor 并行执行。
     * 每批最多读 batchRounds 条可分析消息，不足一批即读完了；批数达到 maxBatches 时停住。
     * from 之后没有可分析消息时 coveredTo 为 null。
     *
     * @param reader    从某条消息 id 之后读一批
     * @param distiller 提炼一批消息，入参为这一批与批次说明；失败应返回占位文本而不是抛出，避免拖垮其它批次
     */
    static DistillResult distillInBatches(long from, int batchRounds, int maxBatches, Executor executor,
                                          BiFunction<Long, Integer, List<AMessage>> reader,
                                          BiFunction<List<AMessage>, String, String> distiller) {
        if (batchRounds <= 0) {
            throw new IllegalArgumentException("dream 每批读取条数必须大于 0");
        }
        List<List<AMessage>> batches = new ArrayList<>();
        List<String> infos = new ArrayList<>();
        Long coveredTo = null;
        boolean truncated = false;
        for (int batch = 1; batch <= maxBatches; batch++) {
            List<AMessage> messages = reader.apply(coveredTo == null ? from : coveredTo, batchRounds);
            if (messages.isEmpty()) {
                break;
            }
            coveredTo = messages.get(messages.size() - 1).getId();
            boolean exhausted = messages.size() < batchRounds;
            batches.add(messages);
            infos.add(batchInfo(batch, exhausted));
            if (exhausted) {
                break;
            }
            truncated = batch == maxBatches;
        }
        if (batches.isEmpty()) {
            return new DistillResult("", null, 0, false);
        }
        List<CompletableFuture<String>> futures = new ArrayList<>();
        for (int i = 0; i < batches.size(); i++) {
            List<AMessage> batch = batches.get(i);
            String info = infos.get(i);
            futures.add(CompletableFuture.supplyAsync(() -> distiller.apply(batch, info), executor));
        }
        List<String> parts = futures.stream().map(CompletableFuture::join).toList();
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

    /** 第一阶段的一批：新对话 + 最新的记忆笔记 → 记忆点。不挂工具，不读旧深记忆；重试后仍失败返回占位文本 */
    private String distillBatch(Long userId, Long conversationId, AModel model, String noteText,
                                List<AMessage> batch, String batchInfo) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("currentDate", LocalDate.now().toString());
        vars.put("batchInfo", batchInfo);
        vars.put("memoryNote", promptAssembler.wrap("memory", noteText));
        vars.put("newRounds", promptAssembler.wrap("history", MemoryNoteUpdateService.renderRounds(batch)));
        NodeRegistry.CompiledPrompt prompt = nodeRegistry.requirePromptByName(PromptScene.MEMORY_DREAM_DISTILL.key());
        String systemPrompt = promptAssembler.secureSystem(prompt.system().render(vars), false);
        String userPrompt = prompt.user().render(vars);
        ChatResponse response = withRetry(agentProperties.getMemory().getDreamCallRetries(), "提炼", userId,
                () -> call(userId, conversationId, model, systemPrompt, userPrompt, null, "提炼"));
        if (response == null) {
            log.warn("[memory] dream 提炼重试后仍失败，该批不产出：userId={}, {}", userId, batchInfo);
            return BATCH_FAILED_TEXT;
        }
        return ChatTexts.text(response);
    }

    /**
     * 第二阶段：提炼结果 + 旧深记忆（+ 记忆笔记）→ 重构深记忆，按需改写记忆笔记。两个记忆工具都挂上。
     * 调用重试 dream-call-retries 次仍失败返回 false：本次不更新深记忆，dream 位置照常前移。
     */
    private boolean restructure(Long userId, Long conversationId, AModel model, MemoryToolContext ctx,
                                String distillate, String deepText, String noteText) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("currentDate", LocalDate.now().toString());
        vars.put("distillate", promptAssembler.wrap("summary", distillate));
        vars.put("deepMemory", promptAssembler.wrap("memory", deepText));
        vars.put("memoryNote", promptAssembler.wrap("memory", noteText));
        vars.put("deepMaxLength", agentProperties.getMemory().getDeepMaxLength());
        vars.put("noteMaxLength", agentProperties.getMemory().getNoteMaxLength());
        NodeRegistry.CompiledPrompt prompt = nodeRegistry.requirePromptByName(PromptScene.MEMORY_DREAM_RESTRUCTURE.key());
        String systemPrompt = promptAssembler.secureSystem(prompt.system().render(vars), false);
        String userPrompt = prompt.user().render(vars);
        ChatResponse response = withRetry(agentProperties.getMemory().getDreamCallRetries(), "重构", userId,
                () -> call(userId, conversationId, model, systemPrompt, userPrompt, ctx, "重构",
                        memoryNoteTools, deepMemoryTools));
        return response != null;
    }

    /** 模型调用重试：失败重试 retries 次，全部失败返回 null、不抛出；每次失败都由 call 记一条失败用量流水 */
    static <T> T withRetry(int retries, String stage, Long userId, Supplier<T> invoke) {
        int attempts = 1 + Math.max(retries, 0);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return invoke.get();
            } catch (Exception e) {
                log.warn("[memory] dream {} 第 {}/{} 次调用失败：userId={}: {}",
                        stage, attempt, attempts, userId, e.getMessage());
            }
        }
        return null;
    }

    /**
     * 一次模型调用与用量流水：ctx 为 null 时不挂工具（提炼阶段），否则挂上记忆工具与工具循环上限。
     * 调用异常记一条失败流水后原样上抛，重试与降级由调用方处理。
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
