package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.provider.TokenUsage;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.entity.AModel;
import com.weiyi.agent.server.service.AUsageLogService;
import com.weiyi.agent.server.req.AUsageLogReq;
import com.weiyi.agent.server.service.model.AModelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 记忆任务的公共件：模型选择与用量流水。笔记更新、dream 各自可指定模型（在关键环节用强模型），
 * 未指定时跟随当前启用的文字模型；指定的模型只要求存在且是文字模型，不要求处于启用状态——
 * 可以专门留一个对聊天下架的强模型给记忆任务用。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryTaskSupport {

    private final AModelService modelService;
    private final AUsageLogService usageLogService;
    private final AgentProperties agentProperties;

    /** 笔记更新使用的文字模型 */
    public AModel noteModel() {
        Long modelId = agentProperties.getMemory().getNoteModelId();
        return modelId != null ? modelService.getModelById(modelId) : modelService.getCurrentModel();
    }

    /** dream 使用的文字模型 */
    public AModel dreamModel() {
        Long modelId = agentProperties.getMemory().getDreamModelId();
        return modelId != null ? modelService.getModelById(modelId) : modelService.getCurrentModel();
    }

    /** 记忆任务用量流水：附属动作，异常只告警不抛，不影响任务结果 */
    public void recordUsage(Long userId, Long modelId, Long conversationId, long latencyMs,
                            int callStatus, String errMsg, TokenUsage tokens) {
        try {
            AUsageLogReq req = new AUsageLogReq();
            req.setUserId(userId);
            req.setModelId(modelId);
            req.setConversationId(conversationId);
            req.setLatencyMs((int) latencyMs);
            req.setCallStatus(callStatus);
            req.setErrMsg(errMsg);
            if (tokens != null) {
                req.setInputTokens(tokens.input());
                req.setCachedTokens(tokens.cached());
                req.setOutputTokens(tokens.output());
            }
            usageLogService.record(req);
        } catch (Exception e) {
            log.warn("[memory] 记忆任务用量记录失败（已忽略）：userId={}, modelId={}: {}", userId, modelId, e.getMessage());
        }
    }
}
