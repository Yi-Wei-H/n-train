package com.weiyi.agent.server.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

@Configuration
public class MemoryExecutorConfig {

    /**
     * dream 第一阶段分批提炼的并行线程池：各批的模型调用互不依赖，并行执行缩短整段 dream 的耗时。
     * 池子大小对齐单次 dream 的批数上限（MemoryDreamService.MAX_BATCHES）；
     * 提炼是分钟级的阻塞 IO，空闲线程允许回收；队列打满退化为提交线程执行，不拒绝。
     */
    @Bean
    public ThreadPoolTaskExecutor dreamDistillExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("dream-distill-");
        executor.setCorePoolSize(5);
        executor.setMaxPoolSize(5);
        executor.setQueueCapacity(32);
        executor.setKeepAliveSeconds(60);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        return executor;
    }
}
