package com.weiyi.task.job;

import com.weiyi.agent.api.api.AgentMemorySweepApi;
import lombok.extern.slf4j.Slf4j;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 记忆 dream 扫描：定时找出有足够新对话的用户，入队 dream 任务整理深记忆（agent 本地完成扫描与入队）。
 * 注意：Quartz 实例化不支持构造注入，必须用字段注入。
 */
@Slf4j
public class MemoryDreamScanJob extends TraceIdJob {

    @Autowired
    private AgentMemorySweepApi agentMemorySweepApi;

    @Override
    protected void handle(JobExecutionContext context) {
        try {
            int enqueued = agentMemorySweepApi.sweepDream();
            if (enqueued > 0) {
                log.info("记忆 dream 扫描：本次入队 {} 个账户", enqueued);
            }
        } catch (Exception e) {
            log.warn("记忆 dream 扫描异常: {}", e.getMessage());
        }
    }

    @Override
    protected String getJobName() {
        return "记忆 dream 扫描";
    }
}
