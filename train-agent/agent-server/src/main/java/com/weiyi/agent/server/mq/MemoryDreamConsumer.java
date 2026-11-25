package com.weiyi.agent.server.mq;

import com.weiyi.agent.server.constant.AgentMqConst;
import com.weiyi.agent.server.service.memory.MemoryDreamService;
import com.weiyi.agent.server.service.memory.MemoryTaskOutboxService;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/** dream 消费者：定时扫描入队的深记忆整理任务 */
@Component
@RocketMQMessageListener(topic = AgentMqConst.TOPIC_MEMORY_DREAM,
        consumerGroup = AgentMqConst.GROUP_MEMORY_DREAM)
public class MemoryDreamConsumer extends MemoryTaskConsumer {

    private final MemoryDreamService dreamService;

    public MemoryDreamConsumer(MemoryTaskOutboxService outboxService, MemoryDreamService dreamService) {
        super(outboxService);
        this.dreamService = dreamService;
    }

    @Override
    protected String name() {
        return "dream";
    }

    @Override
    protected void execute(MemoryTaskEvent event) {
        dreamService.dream(event.getUserId(), event.getConversationId(),
                event.getMessageId(), event.getMemoryEpoch());
    }
}
