package com.weiyi.agent.server.ai.prompt;

import com.weiyi.agent.api.dto.APromptCheckDTO;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.common.core.exception.BusinessException;
import com.weiyi.common.core.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 提示词校验器（语法 + 占位符契约 + 样例预览渲染）：
 * <ul>
 *   <li>契约配置在 Nacos {@code ntrain.agent.orchestration.prompt-contracts}；</li>
 *   <li>命中契约时严格校验允许变量与必含变量；</li>
 *   <li>节点提示词未登记契约时不阻断入库（只提示 warning 并校验语法），便于先建节点再配 Nacos；</li>
 *   <li>非节点提示词（记忆/其他）必须命中契约，未登记则拒绝。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class PromptValidator {

    /** 匹配未转义的模板变量 {varName} */
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("(?<!\\\\)\\{([a-zA-Z0-9_]+)}");

    /** 预览与冒烟渲染使用的已知变量样例值 */
    public static final Map<String, Object> SAMPLE_VARS = Map.ofEntries(
            Map.entry("sessionState", "无"),
            Map.entry("currentState", "QUERY_FILLING"),
            Map.entry("taskSummary", "最近查询：北京→上海 2026-12-15；车票列表 5 条"),
            Map.entry("taskState", "<tool>\n最近查询：北京→上海 2026-12-15\n</tool>"),
            Map.entry("currentDate", "2026-12-13 18:00"),
            Map.entry("longTermMemory", "<memory>\n偏好靠窗二等座\n</memory>"),
            Map.entry("conversationSummary", "<summary>\n用户计划近期前往上海\n</summary>"),
            Map.entry("historyMessages", "用户：你好\n助手：您好，请问有什么可以帮您？"),
            Map.entry("userContent", "明天北京到上海有什么高铁？"),
            Map.entry("cardData", "无"),
            Map.entry("firstInput", "明天北京到上海有什么高铁"),
            Map.entry("noteMaxLength", 3000),
            Map.entry("oldNote", "（空）"),
            Map.entry("deepMemory", "（空）"),
            Map.entry("newRounds", "用户：明天去上海出差"),
            Map.entry("triggerNote", "常规轮数达到阈值触发"),
            Map.entry("memoryNote", "近期计划前往上海出差"),
            Map.entry("batchInfo", "第 1/1 批（共 3 轮）"),
            Map.entry("distillate", "用户经常在工作日往返北京与上海"),
            Map.entry("deepMaxLength", 1500),
            Map.entry("knowledgeSegments", "退票手续费按距发车时间梯次收取"));

    private final AgentProperties agentProperties;

    /** 保存前强校验：存在任何阻断错误即抛 {@link ErrorCode#PROMPT_INVALID} */
    public void assertValid(String contractKey, boolean nodePrompt, String systemPrompt, String userPrompt) {
        APromptCheckDTO result = validate(contractKey, nodePrompt, systemPrompt, userPrompt);
        if (!result.isValid()) {
            throw new BusinessException(ErrorCode.PROMPT_INVALID, String.join("；", result.getErrors()));
        }
    }

    /** 完整校验并返回样例渲染预览 */
    public APromptCheckDTO validate(String contractKey, boolean nodePrompt, String systemPrompt, String userPrompt) {
        APromptCheckDTO dto = new APromptCheckDTO();
        dto.setContractKey(contractKey);

        if (!StringUtils.hasText(systemPrompt)) {
            dto.getErrors().add("system 提示词不能为空");
        }
        if (!StringUtils.hasText(userPrompt)) {
            dto.getErrors().add("user 提示词不能为空");
        }

        AgentProperties.PromptContract contract = findContract(contractKey);
        dto.setContractMatched(contract != null);
        if (contract != null) {
            dto.setAllowedSystemVars(safeList(contract.getSystemAllowed()));
            dto.setRequiredSystemVars(safeList(contract.getSystemRequired()));
            dto.setAllowedUserVars(safeList(contract.getUserAllowed()));
            dto.setRequiredUserVars(safeList(contract.getUserRequired()));
        } else if (!nodePrompt) {
            dto.getErrors().add("未在配置中登记该提示词契约：" + (contractKey == null ? "" : contractKey));
        } else {
            dto.getWarnings().add("节点标识「" + (contractKey == null ? "" : contractKey)
                    + "」尚未在 Nacos 配置中登记变量契约，本次仅校验模板语法");
        }

        PromptTemplate systemTemplate = compileTemplate("system", systemPrompt, dto.getErrors());
        PromptTemplate userTemplate = compileTemplate("user", userPrompt, dto.getErrors());

        Set<String> systemVars = extractPlaceholders(systemPrompt);
        Set<String> userVars = extractPlaceholders(userPrompt);

        if (contract != null) {
            validateSide("system", systemVars, contract.getSystemAllowed(), contract.getSystemRequired(), dto.getErrors());
            validateSide("user", userVars, contract.getUserAllowed(), contract.getUserRequired(), dto.getErrors());
        }

        if (systemTemplate != null) {
            dto.setRenderedSystem(renderPreview("system", systemTemplate, systemVars,
                    contract == null ? null : contract.getSystemAllowed(), dto.getErrors()));
        }
        if (userTemplate != null) {
            dto.setRenderedUser(renderPreview("user", userTemplate, userVars,
                    contract == null ? null : contract.getUserAllowed(), dto.getErrors()));
        }

        dto.setValid(dto.getErrors().isEmpty());
        return dto;
    }

    /** 仅校验并编译单侧模板（供 NodeRegistry 加载期与保存校验使用，立即做一次干跑渲染暴露语法错误） */
    public PromptTemplate compile(String rawTemplate) {
        PromptTemplate template = new PromptTemplate(rawTemplate);
        Map<String, Object> vars = new LinkedHashMap<>(SAMPLE_VARS);
        for (String var : extractPlaceholders(rawTemplate)) {
            vars.putIfAbsent(var, "（示例：" + var + "）");
        }
        String rendered = template.render(vars);
        if (rendered.contains("{") || rendered.contains("}")) {
            throw new IllegalArgumentException("存在未闭合或无法解析的模板花括号");
        }
        return template;
    }

    public AgentProperties.PromptContract findContract(String contractKey) {
        if (!StringUtils.hasText(contractKey)) {
            return null;
        }
        Map<String, AgentProperties.PromptContract> contracts =
                agentProperties.getOrchestration().getPromptContracts();
        return contracts == null ? null : contracts.get(contractKey.trim());
    }

    private PromptTemplate compileTemplate(String side, String raw, List<String> errors) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return compile(raw);
        } catch (Exception e) {
            errors.add(side + " 提示词模板语法错误：" + briefMessage(e));
            return null;
        }
    }

    private void validateSide(String side, Set<String> actualVars, List<String> allowed, List<String> required,
                              List<String> errors) {
        Set<String> allowedSet = new LinkedHashSet<>(safeList(allowed));
        for (String var : actualVars) {
            if (!allowedSet.contains(var)) {
                errors.add(side + " 存在未提供的变量：{" + var + "}");
            }
        }
        for (String req : safeList(required)) {
            if (!actualVars.contains(req)) {
                errors.add(side + " 缺少必含变量：{" + req + "}");
            }
        }
    }

    private String renderPreview(String side, PromptTemplate template, Set<String> actualVars,
                                 List<String> allowed, List<String> errors) {
        Map<String, Object> vars = new LinkedHashMap<>();
        if (allowed != null) {
            for (String key : allowed) {
                vars.put(key, SAMPLE_VARS.getOrDefault(key, "（示例：" + key + "）"));
            }
        } else {
            vars.putAll(SAMPLE_VARS);
            for (String var : actualVars) {
                vars.putIfAbsent(var, "（示例：" + var + "）");
            }
        }
        try {
            String rendered = template.render(vars);
            if (rendered.contains("{") || rendered.contains("}")) {
                errors.add(side + " 预览渲染后仍残留花括号（存在非法或未识别占位符）");
            }
            return rendered;
        } catch (Exception e) {
            errors.add(side + " 预览渲染失败：" + briefMessage(e));
            return null;
        }
    }

    static Set<String> extractPlaceholders(String raw) {
        Set<String> vars = new LinkedHashSet<>();
        if (!StringUtils.hasText(raw)) {
            return vars;
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(raw);
        while (matcher.find()) {
            vars.add(matcher.group(1));
        }
        return vars;
    }

    private List<String> safeList(List<String> source) {
        return source == null ? List.of() : new ArrayList<>(source);
    }

    private String briefMessage(Exception e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }
}
