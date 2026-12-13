package com.weiyi.agent.server.service.chat;
import com.weiyi.agent.server.service.AUsageLogService;
import com.weiyi.agent.server.service.conversation.AMessageService;
import com.weiyi.agent.server.service.model.AModelService;

import com.weiyi.agent.server.ai.provider.LlmProviderRegistry;
import com.weiyi.agent.server.ai.prompt.PromptAssembler;
import com.weiyi.agent.server.constant.PromptScene;
import com.weiyi.agent.server.ai.prompt.StructuredOutputInvoker;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.dto.IntentDecision;
import com.weiyi.agent.server.dto.TaskSwitchDecision;
import com.weiyi.agent.server.entity.AModel;
import com.weiyi.agent.server.entity.ANode;
import com.weiyi.agent.server.ai.tool.WorkMemory;
import com.weiyi.agent.server.ai.tool.WorkMemoryStore;
import com.weiyi.agent.server.ai.tool.WorkState;
import com.weiyi.agent.server.service.NodeRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 意图路由与任务切换判定：IDLE 顶层路由 + 非 IDLE 状态内切换。
 * 路由调用 temperature 低、非流式、工具集为空；结构化失败或落到停用节点降级兜底节点 chat，不阻断主回复。
 * 合法意图集与节点提示词均来自 {@link NodeRegistry}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IntentRouterService {

    private final AModelService modelService;
    private final LlmProviderRegistry llmProviderRegistry;
    private final NodeRegistry nodeRegistry;
    private final PromptAssembler promptAssembler;
    private final StructuredOutputInvoker structuredOutputInvoker;
    private final AMessageService messageService;
    private final WorkMemoryStore workMemoryStore;
    private final AUsageLogService usageLogService;
    private final AgentProperties agentProperties;

    /**
     * IDLE 顶层路由：返回归一化意图（非法枚举/低置信/结构化失败 → chat 或 clarify；rag → chat）。
     */
    public String route(Long userId, Long conversationId, String currentInput) {
        AModel model = modelService.getCurrentModel();
        long start = System.currentTimeMillis();
        try {
            String intent = doRoute(model, userId, conversationId, currentInput);
            recordRouterUsage(userId, model.getId(), conversationId,
                    System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_SUCCESS, null);
            return intent;
        } catch (Exception e) {
            recordRouterUsage(userId, model.getId(), conversationId,
                    System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_FAIL, e.getMessage());
            throw e;
        }
    }

    private String doRoute(AModel model, Long userId, Long conversationId, String currentInput) {
        BeanOutputConverter<IntentDecision> converter = new BeanOutputConverter<>(IntentDecision.class);
        ANode root = nodeRegistry.requireRootNode();
        NodeRegistry.CompiledPrompt prompt = nodeRegistry.requirePromptByNodeId(root.getId());
        String systemPrompt = promptAssembler.secureSystem(prompt.system().render(), false);
        String userPrompt = prompt.user().render(Map.of(
                "sessionState", sessionStateText(conversationId),
                "historyMessages", messageService.latestAsText(conversationId,
                        agentProperties.getRouter().getRouterMessageCount()),
                "userContent", currentInput));
        // 路由喂近期消息文本，历史可能含敏感词：用无 SafeGuard 客户端（入口守卫是输入防线）
        String fallback = nodeRegistry.fallbackIntentKey();
        IntentDecision decision = structuredOutputInvoker.invoke(
                llmProviderRegistry.getChatClientWithoutSafeguard(model.getId()),
                systemPrompt, userPrompt, converter, new IntentDecision(fallback, 0.0, "FALLBACK"),
                "intent-router");
        String intent = normalizeIntent(decision);
        log.info("[router] userId={}, conversationId={}, intent={}, confidence={}, reason={}",
                userId, conversationId, intent, decision.confidence(), decision.reasonCode());
        return intent;
    }

    /**
     * 非 IDLE 状态内切换判定：CONTINUE / SWITCH / SIDE（SIDE 仅查票有效，其余安全默认 CONTINUE）；
     * 失败默认 CONTINUE。返回归一化决策。
     */
    public String switchDecision(Long userId, Long conversationId, String currentState, String currentInput) {
        AModel model = modelService.getCurrentModel();
        long start = System.currentTimeMillis();
        try {
            String decision = doSwitchDecision(model, conversationId, currentState, currentInput);
            recordRouterUsage(userId, model.getId(), conversationId,
                    System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_SUCCESS, null);
            return decision;
        } catch (Exception e) {
            recordRouterUsage(userId, model.getId(), conversationId,
                    System.currentTimeMillis() - start, AgentConstants.CALL_STATUS_FAIL, e.getMessage());
            throw e;
        }
    }

    private String doSwitchDecision(AModel model, Long conversationId, String currentState, String currentInput) {
        BeanOutputConverter<TaskSwitchDecision> converter = new BeanOutputConverter<>(TaskSwitchDecision.class);
        NodeRegistry.CompiledPrompt prompt = nodeRegistry.requirePromptByName(PromptScene.TASK_SWITCH.key());
        String systemPrompt = promptAssembler.secureSystem(prompt.system().render(), false);
        String userPrompt = prompt.user().render(Map.of(
                "currentState", currentState,
                "taskSummary", taskSummaryText(conversationId),
                "historyMessages", messageService.latestAsText(conversationId,
                        agentProperties.getRouter().getRouterMessageCount()),
                "userContent", currentInput));
        TaskSwitchDecision decision = structuredOutputInvoker.invoke(
                llmProviderRegistry.getChatClientWithoutSafeguard(model.getId()),
                systemPrompt, userPrompt, converter,
                new TaskSwitchDecision(AgentConstants.SWITCH_CONTINUE), "task-switch");
        String result = decision.decision() == null ? AgentConstants.SWITCH_CONTINUE : decision.decision().toUpperCase();
        if (!AgentConstants.SWITCH_CONTINUE.equals(result) && !AgentConstants.SWITCH_SWITCH.equals(result)
                && !AgentConstants.SWITCH_SIDE.equals(result)) {
            result = AgentConstants.SWITCH_CONTINUE;
        }
        if (AgentConstants.SWITCH_SIDE.equals(result) && !AgentConstants.FSM_QUERY.equals(currentState)) {
            // SIDE 只对查票补槽有效，其他状态收到由服务端改安全默认
            result = AgentConstants.SWITCH_CONTINUE;
        }
        if (!AgentConstants.SWITCH_SWITCH.equals(result) && requestsOtherBusinessTask(currentInput, currentState)) {
            // 确定性兜底：明确的购票/退票诉求不依赖模型判断——查票任务中“帮我下单”曾被按信息相关性
            // 误判 CONTINUE，导致购票诉求锁死在查票分支（2026-11-28 实测）。SWITCH 只触发清实体重路由，
            // 不是直接进入业务分支；否定/取消类表述已在 requestsOtherBusinessTask 内排除，交还模型判定。
            log.info("[router] 确定性切换兜底命中：state={} → SWITCH", currentState);
            result = AgentConstants.SWITCH_SWITCH;
        }
        log.info("[router] conversationId={}, state={}, decision={}", conversationId, currentState, result);
        return result;
    }

    /** 否定/取消线索：出现时不可强制切换——"不需要下单了""先不买了"是取消或否定，误判 SWITCH 会清空
     * 工作记忆（查询快照、待确认镜像）；此时交还任务切换模型按模板判定（取消当前任务判 CONTINUE 由分支处理） */
    private static final Set<String> NEGATION_CUES = Set.of(
            "不用", "不要", "不需", "无需", "先不", "暂不", "取消", "算了", "免了",
            "不买", "不订", "不退", "不下", "别买", "别订", "别退");

    /** 输入是否明确诉求另一项业务任务：购票词在非购票状态、退票词在非退票状态命中；含否定线索时放行给模型判定 */
    private boolean requestsOtherBusinessTask(String input, String currentState) {
        if (input == null || input.isBlank()) {
            return false;
        }
        if (NEGATION_CUES.stream().anyMatch(input::contains)) {
            return false;
        }
        boolean buyRequest = input.contains("下单") || input.contains("购票")
                || input.contains("买票") || input.contains("订票");
        boolean refundRequest = input.contains("退票") || input.contains("退款");
        if (buyRequest && !AgentConstants.FSM_BUY.equals(currentState)) {
            return true;
        }
        return refundRequest && !AgentConstants.FSM_REFUND.equals(currentState);
    }

    /** 路由/切换调用的附属用量流水（结构化调用不透传 token，仅记次数与耗时；失败只告警不阻断） */
    private void recordRouterUsage(Long userId, Long modelId, Long conversationId,
                                   long latencyMs, int callStatus, String errMsg) {
        try {
            com.weiyi.agent.server.req.AUsageLogReq req = new com.weiyi.agent.server.req.AUsageLogReq();
            req.setUserId(userId);
            req.setModelId(modelId);
            req.setConversationId(conversationId);
            req.setLatencyMs((int) latencyMs);
            req.setCallStatus(callStatus);
            req.setErrMsg(errMsg);
            usageLogService.record(req);
        } catch (Exception e) {
            log.warn("[router] 用量记录失败（已忽略）：{}", e.getMessage());
        }
    }

    /** 意图 → FSM 分支状态映射（从节点树取 fsm_state，缺省回落 CHAT） */
    public String intentToFsm(String intent) {
        ANode node = nodeRegistry.findEnabledNodeByKey(intent);
        if (node != null && StringUtils.hasText(node.getFsmState())) {
            return node.getFsmState().trim();
        }
        return AgentConstants.FSM_CHAT;
    }

    /** 输出二次校验与归一化：不在启用子节点集合内（含已停用节点）→ 兜底 chat；低置信 → clarify */
    String normalizeIntent(IntentDecision decision) {
        String fallback = nodeRegistry.fallbackIntentKey();
        Set<String> enabledIntents = nodeRegistry.enabledRootChildren().stream()
                .map(ANode::getNodeKey)
                .collect(Collectors.toSet());
        String intent = decision.intent();
        if (intent == null || !enabledIntents.contains(intent)) {
            return fallback;
        }
        Double confidence = decision.confidence();
        if (confidence == null || confidence < 0 || confidence > 1) {
            return fallback;
        }
        if (confidence < agentProperties.getRouter().getConfidenceThreshold()) {
            return enabledIntents.contains(AgentConstants.INTENT_CLARIFY)
                    ? AgentConstants.INTENT_CLARIFY : fallback;
        }
        return intent;
    }

    /** 会话状态摘要（路由 user 模板槽位）：FSM 状态 + 子状态 */
    private String sessionStateText(Long conversationId) {
        WorkState state = workMemoryStore.getState(conversationId);
        if (AgentConstants.FSM_IDLE.equals(state.getState())) {
            return "无";
        }
        return state.getState() + (state.getAgentSub() == null ? "" : "（" + state.getAgentSub() + "）");
    }

    /** 任务摘要（切换判定槽位）：最近查询条件与车票快照的存在性描述 */
    private String taskSummaryText(Long conversationId) {
        WorkMemory memory = workMemoryStore.getMemory(conversationId);
        WorkMemory.LastQuery lastQuery = memory.getLastQuery();
        if (lastQuery == null && (memory.getLastTickets() == null || memory.getLastTickets().getItems().isEmpty())) {
            return "无";
        }
        StringBuilder sb = new StringBuilder();
        if (lastQuery != null) {
            sb.append("最近查询：").append(lastQuery.getFromName()).append("→").append(lastQuery.getToName())
                    .append(" ").append(lastQuery.getRideDate());
        }
        if (memory.getLastTickets() != null && !memory.getLastTickets().getItems().isEmpty()) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append("车票列表 ").append(memory.getLastTickets().getItems().size()).append(" 条");
        }
        return sb.toString();
    }
}
