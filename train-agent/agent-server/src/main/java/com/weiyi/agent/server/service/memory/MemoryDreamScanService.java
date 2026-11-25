package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.dto.ADreamCandidateDTO;
import com.weiyi.agent.server.mapper.AMessageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * dream 的唯一入口：找出需要整理深记忆的账户，逐个入队 dream 任务；不提供按账户触发。
 * agent 自己不排程，由 train-task 的定时任务到点经 Feign 调用。
 * 候选账户由一条按账户聚合的查询给出：开关开启、dream 位置以后可分析的用户轮达到最少轮数、距上次 dream 成功不短于最小间隔。
 * 多实例同时扫描时靠 Outbox 唯一键去重，同一条任务只有一方入队成功。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryDreamScanService {

    private final AMessageMapper messageMapper;
    private final MemoryTaskOutboxService outboxService;
    private final AgentProperties agentProperties;

    /**
     * 扫描一次并入队，返回新入队的账户数。
     * dream 停用时直接跳过；单个账户入队失败不影响其它账户；候选查询异常原样上抛，由定时任务记日志。
     */
    public int scan() {
        AgentProperties.Memory config = agentProperties.getMemory();
        if (!Boolean.TRUE.equals(config.getDreamEnabled())) {
            log.info("[memory] dream 已停用（dream-enabled=false），跳过扫描");
            return 0;
        }
        List<ADreamCandidateDTO> candidates = messageMapper.selectDreamCandidates(
                config.getDreamMinNewRounds(), config.getDreamMinIntervalHours());
        int enqueued = 0;
        for (ADreamCandidateDTO candidate : candidates) {
            try {
                if (outboxService.enqueueDream(candidate.getUserId(), candidate.getConversationId(),
                        candidate.getLastMessageId(), candidate.getMemoryEpoch())) {
                    enqueued++;
                }
            } catch (Exception e) {
                // 单个账户入队失败不影响其它账户；没入队的账户下次扫描仍会命中
                log.warn("[memory] dream 任务入队失败：userId={}, lastMessageId={}: {}",
                        candidate.getUserId(), candidate.getLastMessageId(), e.getMessage());
            }
        }
        log.info("[memory] dream 扫描完成：候选 {} 个账户，新入队 {} 个", candidates.size(), enqueued);
        return enqueued;
    }
}
