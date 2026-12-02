package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.common.core.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 对话内显式记忆指令（"记住 / 忘掉 / 你记得我什么 / 清空"）：识别后同步执行并返回固定回复文案，
 * 替代当轮模型回复——模型不能自行宣布"已记住"。识别未命中返回 empty，走正常模型链路。
 * 例外是"你记得我什么"：记忆开启时不再原文直出，交由 chat 分支依据两份文档作答（见 isMemoryQuery）；
 * 只有记忆关闭时才用固定文案说明。原文直出和窗口内对话的口径打架——对话里刚说的偏好要满 20 轮才落盘，
 * 直出只能是"没有"，而模型在同一窗口里一直在说"记下了"。
 * 清空属高影响操作，对话内只引导到记忆管理页（需要二次确认，不在聊天流里做两段式状态）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryCommandService {

    /** 显式保存：记住X / 以后都X / 帮我记住X */
    private static final Pattern RECORD =
            Pattern.compile("^(?:请|帮我|麻烦)?记住[：:，,]?|以后(?:都|记得|总是)(.*)$");

    /** 记忆查询：容许「你现在还」「还」这类口语插入 */
    private static final Pattern QUERY = Pattern.compile(
            "你(现在)?(还)?记得我(些)?什么|你了解我(的偏好|什么)|我保存(过|了)什么记忆");

    /** 清空全部 */
    private static final Pattern CLEAR = Pattern.compile("清空(所有|全部)?记忆");

    /** 词表为空时使用的永不匹配正则 */
    private static final Pattern NEVER = Pattern.compile("(?!x)x");

    private final MemoryService memoryService;
    private final MemoryDocumentService documentService;
    private final MemoryCommandValidator validator;
    private final AgentProperties agentProperties;

    /** 遗忘指令的正则：随配置的词表惰性编译一次 */
    private volatile Pattern forgetPattern;

    /**
     * 一次显式记忆指令的执行结果。
     *
     * @param text   固定回复文案
     * @param forget 本轮是否为"忘掉X / 禁止X"指令——是则这一轮落库时要额外触发一次记忆笔记更新
     */
    public record Reply(String text, boolean forget) {
    }

    /** 识别并执行显式记忆指令；返回固定回复，未命中返回 empty。 */
    public Optional<Reply> tryExecute(Long userId, String content) {
        String text = content == null ? "" : content.strip();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        if (CLEAR.matcher(text).find()) {
            return Optional.of(new Reply("清空记忆影响较大，为避免误操作请在「设置 → 记忆」页面确认后清空。"
                    + "清空后长期记忆不再保留，当前对话不受影响。", false));
        }
        if (QUERY.matcher(text).find()) {
            return memoryService.enabled(userId)
                    ? Optional.empty()
                    : Optional.of(new Reply("长期记忆当前是关闭的，没有在使用任何记忆。"
                            + "想使用的话，可以在「设置 → 记忆」里开启。", false));
        }
        String recordContent = parseRecord(text);
        if (recordContent != null) {
            return Optional.of(new Reply(record(userId, recordContent), false));
        }
        Optional<String> forgetTarget = parseForget(text);
        if (forgetTarget.isPresent()) {
            return Optional.of(forgetTarget.get().isEmpty()
                    ? new Reply("想忘掉哪条记忆？可以描述内容关键词，例如“忘掉靠窗偏好”。", false)
                    : forget(userId, text));
        }
        return Optional.empty();
    }

    private String parseRecord(String text) {
        var m = RECORD.matcher(text);
        if (!m.find()) {
            return null;
        }
        // "以后都X" 捕获组在第二臂；"记住X" 取 find() 之后余段
        if (m.group(1) != null) {
            return m.group(1).strip();
        }
        String rest = text.substring(m.end()).strip();
        return rest.isEmpty() ? null : rest;
    }

    /**
     * 遗忘指令：消息以词表里的词开头（可带"请 / 帮我 / 麻烦"和"我 / 我的"），后面跟要忘掉或禁止的内容。
     * 只认陈述句——"禁止携带的物品有哪些？"这类提问开头也是"禁止"，不能被当成指令。
     *
     * @return 指令后面的内容（只有词本身时为空串）；不是遗忘指令返回 empty
     */
    Optional<String> parseForget(String text) {
        if (looksLikeQuestion(text)) {
            return Optional.empty();
        }
        var m = forgetPattern().matcher(text);
        return m.matches() ? Optional.of(m.group(1).strip()) : Optional.empty();
    }

    private boolean looksLikeQuestion(String text) {
        return text.indexOf('?') >= 0 || text.indexOf('？') >= 0 || text.endsWith("吗") || text.endsWith("呢");
    }

    private Pattern forgetPattern() {
        Pattern pattern = forgetPattern;
        if (pattern == null) {
            List<String> keywords = agentProperties.getMemory().getForgetKeywords();
            if (keywords == null || keywords.isEmpty()) {
                return NEVER;
            }
            // 长词在前，"不要再记"不会被更短的词截断
            String alternation = keywords.stream().map(String::strip).distinct()
                    .sorted((a, b) -> Integer.compare(b.length(), a.length()))
                    .map(Pattern::quote).reduce((a, b) -> a + "|" + b).orElse("");
            pattern = alternation.isEmpty() ? NEVER
                    : Pattern.compile("^(?:请|帮我|麻烦)?(?:" + alternation + ")(?:我的?)?(.*)$");
            forgetPattern = pattern;
        }
        return pattern;
    }

    /**
     * 是否在问自己的记忆（"你记得我什么 / 你了解我什么"）。这类提问由 chat 分支作答——深记忆与记忆笔记
     * 只有 chat 模板装配，所以编排方命中后让该轮固定走 chat，任何任务状态下都不例外，下一轮回到原任务。
     */
    public boolean isMemoryQuery(String content) {
        return content != null && QUERY.matcher(content.strip()).find();
    }

    private String record(Long userId, String content) {
        if (!memoryService.enabled(userId)) {
            return "长期记忆总开关当前是关闭的，请先在「设置 → 记忆」页面开启后再让我记住信息。";
        }
        if (validator.isTemporaryExpression(content)) {
            return "这看起来是本次的临时偏好，只对当前对话生效，未保存为长期记忆；想长期记住请说“以后都……”";
        }
        try {
            validator.validateContent(content);
        } catch (BusinessException e) {
            log.warn("[memory] 显式保存被拒绝：userId={}, reason={}", userId, e.getMessage());
            return "这条内容不适合保存为长期记忆（可能包含敏感信息或过长），可以换个更简洁的说法再试。";
        }
        String line = "- " + content.strip() + " [已确认] [" + LocalDate.now() + "] 依据：用户明确要求";
        if (!documentService.appendNote(userId, line)) {
            return "记忆笔记已经写满，这条内容没能保存。可以对我说“忘掉……”去掉用不上的内容，或在「设置 → 记忆」页面清空记忆笔记后再试。";
        }
        return "已记住：" + content.strip();
    }

    /**
     * "忘掉X / 禁止X"：只负责触发一次笔记更新，具体怎么处理交给记忆 AI——要忘掉的内容在笔记里就删掉，
     * 在深记忆里就记一句"用户说忘掉深记忆里的 X"，本身是一条约束的就记成约束。所以回复原样引用用户原话，不替模型下结论。
     */
    private Reply forget(Long userId, String text) {
        if (memoryService.enabled(userId)) {
            return new Reply("收到，已记下你的要求：「" + text + "」，相关的记忆会按它调整。", true);
        }
        return new Reply("长期记忆总开关当前是关闭的，没有在使用任何记忆，这条要求未记录；"
                + "如需删除某条已保留的内容，重新开启后可以对我说“忘掉……”，或在「设置 → 记忆」页面清空。", false);
    }
}
