package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.ToolGroup;
import com.weiyi.agent.server.entity.AMemoryNote;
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
 * 记忆笔记工具：读取、整篇覆写当前账户的记忆笔记。只注册给记忆 AI（笔记更新与 dream），
 * 对话分支的工具白名单不变，对话模型看不到它。
 * 服务端不解析文档结构，只做不依赖结构的检查——长度上限、敏感信息与操作性指令；
 * 不通过时返回错误而不是抛出，模型可以在同一次调用里压缩或改写后重试，不必整批放弃。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryNoteTools {

    private final MemoryDocumentService documentService;
    private final MemoryCommandValidator validator;
    private final AgentProperties agentProperties;

    @Tool(name = "readMemoryNote",
            description = "读取当前账户记忆笔记的全文。笔记已在提示词中给出，一般无需调用；"
                    + "只在写入被告知版本冲突时，用它获取最新笔记")
    @ToolMeta(displayName = "读记忆笔记", group = ToolGroup.MEMORY, riskLevel = 1, sortNo = 9)
    public String read(ToolContext toolContext) {
        MemoryToolContext ctx = MemoryToolContext.from(toolContext);
        AMemoryNote note = documentService.noteOf(ctx.getUserId());
        ctx.setNoteVersion(note == null ? null : note.getVersion());
        String body = note == null || note.getContent() == null || note.getContent().isBlank()
                ? "（空）" : note.getContent();
        return MemoryToolResults.render("当前记忆笔记全文：\n" + body);
    }

    @Tool(name = "writeMemoryNote",
            description = "用传入的整篇 Markdown 覆写当前账户的记忆笔记（整篇替换，不是追加）；"
                    + "所有条目都已用不上时提交空字符串")
    @ToolMeta(displayName = "写记忆笔记", group = ToolGroup.MEMORY, riskLevel = 2, sortNo = 10)
    public String write(
            @ToolParam(description = "新的记忆笔记全文（Markdown）") String content,
            ToolContext toolContext) {
        MemoryToolContext ctx = MemoryToolContext.from(toolContext);
        ctx.markNoteWriteAttempted();
        int max = agentProperties.getMemory().getNoteMaxLength();
        if (content == null) {
            return MemoryToolResults.render("未写入：内容不能为空。要清空笔记请提交空字符串。");
        }
        if (content.length() > max) {
            return MemoryToolResults.render("未写入：记忆笔记超过长度上限（本次 " + content.length()
                    + " 字符，上限 " + max + " 字符）。请压缩后重新提交：合并重复条目，去掉已经用不上的条目，"
                    + "每条只保留记录时间、状态、依据和事实本身。");
        }
        try {
            validator.validateSafety(content);
        } catch (BusinessException e) {
            return MemoryToolResults.render("未写入：内容未通过检查（含证件号、手机号、密码等敏感信息，"
                    + "或要求改变安全标准的操作性指令）。请去掉相关内容后重新提交。");
        }
        try {
            MemoryWriteResult result = documentService.saveNoteByTask(ctx.getUserId(), content,
                    ctx.getMemoryEpoch(), ctx.getNoteVersion(), ctx.getNoteCoveredTo());
            if (result == MemoryWriteResult.OK) {
                ctx.clearToolFailed();
                ctx.markNoteWritten();
                ctx.setNoteVersion(ctx.getNoteVersion() == null ? 0 : ctx.getNoteVersion() + 1);
                log.info("[memory] 记忆笔记已由记忆任务写入：userId={}, length={}", ctx.getUserId(), content.length());
            }
            return MemoryToolResults.render(MemoryToolResults.describe(result, "记忆笔记", content.length()));
        } catch (Exception e) {
            ctx.markToolFailed();
            log.error("[memory] 记忆笔记写入异常：userId={}", ctx.getUserId(), e);
            return MemoryToolResults.render("未写入：存储暂时不可用。请结束本次整理，不要再重试。");
        }
    }
}
