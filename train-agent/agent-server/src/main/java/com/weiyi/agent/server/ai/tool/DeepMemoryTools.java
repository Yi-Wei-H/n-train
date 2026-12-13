package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.ToolGroup;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import com.weiyi.agent.server.service.memory.MemoryCommandValidator;
import com.weiyi.agent.server.service.memory.MemoryDocumentService;
import com.weiyi.agent.server.service.memory.MemoryWriteResult;
import com.weiyi.common.core.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * 深记忆工具：读取、整篇覆写当前账户的深记忆。只注册给 dream 的重构阶段——dream 是深记忆的唯一写入者，
 * 笔记更新与对话分支都看不到它。
 * 服务端不解析文档结构，只做不依赖结构的检查——长度上限、敏感信息与操作性指令、长度骤减复核；
 * 不通过时返回错误而不是抛出，模型可以在同一次调用里改写后重试，不必整批放弃。
 * 写入顺序有一条约束：本次调用里记忆笔记提交过却没有写入成功时，深记忆不写入——降到笔记的条目
 * 必须先写进笔记，才能从深记忆里去掉，否则两边都没有这条内容。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeepMemoryTools {

    private final MemoryDocumentService documentService;
    private final MemoryCommandValidator validator;
    private final AgentProperties agentProperties;

    @Tool(name = "readDeepMemory",
            description = "读取当前账户深记忆的全文。深记忆已在提示词中给出，一般无需调用；"
                    + "只在写入被告知版本冲突时，用它获取最新内容")
    @ToolMeta(displayName = "读深记忆", group = ToolGroup.MEMORY, riskLevel = 1, sortNo = 11)
    public String read(ToolContext toolContext) {
        MemoryToolContext ctx = MemoryToolContext.from(toolContext);
        AUserMemoryDeep deep = documentService.deepOf(ctx.getUserId());
        ctx.setDeepVersion(deep == null ? null : deep.getVersion());
        String body = deep == null || deep.getContent() == null || deep.getContent().isBlank()
                ? "（空）" : deep.getContent();
        return MemoryToolResults.render("当前深记忆全文：\n" + body);
    }

    @Tool(name = "writeDeepMemory",
            description = "用传入的整篇 Markdown 覆写当前账户的深记忆（整篇替换，不是追加）；"
                    + "所有内容都不再成立时提交空字符串")
    @ToolMeta(displayName = "写深记忆", group = ToolGroup.MEMORY, riskLevel = 2, sortNo = 12)
    public String write(
            @ToolParam(description = "新的深记忆全文（Markdown）") String content,
            ToolContext toolContext) {
        MemoryToolContext ctx = MemoryToolContext.from(toolContext);
        ctx.markDeepWriteAttempted();
        if (ctx.isNoteWriteAttempted() && !ctx.isNoteWritten()) {
            return MemoryToolResults.render("未写入深记忆：记忆笔记上一次没有提交成功。需要降到笔记的条目要先写进记忆笔记，"
                    + "才能从深记忆里去掉。请先按记忆笔记工具返回的原因修改并成功提交记忆笔记，再提交深记忆。");
        }
        int max = agentProperties.getMemory().getDeepMaxLength();
        if (content == null) {
            return MemoryToolResults.render("未写入：内容不能为空。要清空深记忆请提交空字符串。");
        }
        if (content.length() > max) {
            return MemoryToolResults.render("未写入：深记忆超过长度上限（本次 " + content.length()
                    + " 字符，上限 " + max + " 字符）。请压缩后重新提交：合并重复的条目，改写已经过时的表述，"
                    + "只保留人物画像和已经确定的事。");
        }
        try {
            validator.validateSafety(content);
        } catch (BusinessException e) {
            return MemoryToolResults.render("未写入：内容未通过检查（含证件号、手机号、密码等敏感信息，"
                    + "或要求改变安全标准的操作性指令）。请去掉相关内容后重新提交。");
        }
        double shrinkRatio = agentProperties.getMemory().getDeepShrinkRatio();
        AUserMemoryDeep old = documentService.deepOf(ctx.getUserId());
        int oldLength = old == null || old.getContent() == null ? 0 : old.getContent().length();
        if (!ctx.isShrinkReviewed() && shrunkBelow(content.length(), oldLength, shrinkRatio)) {
            // 只退回这一次：模型原样重新提交也写入，不拦它的决定
            ctx.markShrinkReviewed();
            return MemoryToolResults.render(shrinkReview(content, content.length(), oldLength, shrinkRatio));
        }
        try {
            MemoryWriteResult result = documentService.saveDeepByTask(ctx.getUserId(), content,
                    ctx.getMemoryEpoch(), ctx.getDeepVersion(), ctx.getModelId());
            if (result == MemoryWriteResult.OK) {
                ctx.markDeepWritten();
                ctx.setDeepVersion(ctx.getDeepVersion() == null ? 0 : ctx.getDeepVersion() + 1);
                log.info("[memory] 深记忆已由记忆任务写入：userId={}, length={}", ctx.getUserId(), content.length());
            }
            return MemoryToolResults.render(MemoryToolResults.describe(result, "深记忆", content.length()));
        } catch (Exception e) {
            log.error("[memory] 深记忆写入异常：userId={}", ctx.getUserId(), e);
            return MemoryToolResults.render("未写入：存储暂时不可用。请结束本次整理，不要再重试。");
        }
    }

    /**
     * 新文档是否短到要复核：不到旧文档的 shrinkRatio（旧文档为空不比较）。
     * 放大到千倍取整后再比，比例是小数时边界上不受浮点误差影响。
     */
    static boolean shrunkBelow(int newLength, int oldLength, double shrinkRatio) {
        if (oldLength <= 0) {
            return false;
        }
        return newLength * 1000L < Math.round(oldLength * shrinkRatio * 1000.0);
    }

    /** 长度骤减的复核退回：新文档原样发回，后面说明为什么没写入、复核要求、怎么放行 */
    static String shrinkReview(String content, int newLength, int oldLength, double shrinkRatio) {
        return "本次提交没有写入，需要你复核一次。\n\n"
                + "你提交的新深记忆：\n" + content + "\n\n"
                + "为什么没写入：新深记忆 " + newLength + " 字符，不到旧深记忆 " + oldLength + " 字符的 "
                + Math.round(shrinkRatio * 100) + "%，重写时可能整段漏掉了内容。\n"
                + "复核要求：逐项检查旧深记忆里仍然成立的内容，有没有漏写进新文档；漏了就补上。\n"
                + "怎么放行：再次提交 writeDeepMemory 就会写入。如果确实是有意精简，原样重新提交即可。";
    }
}
