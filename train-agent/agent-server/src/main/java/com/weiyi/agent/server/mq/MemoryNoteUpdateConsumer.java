package com.weiyi.agent.server.mq;

import com.weiyi.agent.server.constant.AgentMqConst;
import com.weiyi.agent.server.service.memory.MemoryNoteUpdateService;
import com.weiyi.agent.server.service.memory.MemoryTaskOutboxService;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/** 记忆笔记更新消费者：常规更新与用户"忘掉X"触发的更新走同一主题，由任务的触发类型区分 */
@Component
@RocketMQMessageListener(topic = AgentMqConst.TOPIC_MEMORY_NOTE_UPDATE,
        consumerGroup = AgentMqConst.GROUP_MEMORY_NOTE_UPDATE)
public class MemoryNoteUpdateConsumer extends MemoryTaskConsumer {

    private final MemoryNoteUpdateService noteUpdateService;

    public MemoryNoteUpdateConsumer(MemoryTaskOutboxService outboxService, MemoryNoteUpdateService noteUpdateService) {
        super(outboxService);
        this.noteUpdateService = noteUpdateService;
    }

    @Override
    protected String name() {
        return "记忆笔记更新";
    }

    @Override
    protected void execute(MemoryTaskEvent event) {
        noteUpdateService.update(event.getUserId(), event.getConversationId(),
                event.getMessageId(), event.getTaskType(), event.getMemoryEpoch());
    }
}
