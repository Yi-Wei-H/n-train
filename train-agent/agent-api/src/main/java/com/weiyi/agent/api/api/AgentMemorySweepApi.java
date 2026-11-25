package com.weiyi.agent.api.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * agent 域巡检接口（train-task 定时触发）：记忆任务扫描。
 */
@FeignClient(name = "train-agent", contextId = "agentMemorySweepApi")
public interface AgentMemorySweepApi {

    /** dream 扫描：找出需要整理深记忆的用户逐个入队 dream 任务，返回新入队的用户数 */
    @PostMapping("/ag/memory/sweep/dream")
    int sweepDream();
}
