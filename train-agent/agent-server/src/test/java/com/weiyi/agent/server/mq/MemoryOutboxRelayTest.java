package com.weiyi.agent.server.mq;

import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.AgentMqConst;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Outbox 任务类型到主题的路由：记忆笔记的两种触发走同一主题，未知类型报错而不是投到错误主题 */
class MemoryOutboxRelayTest {

    @Test
    @DisplayName("任务类型路由到各自的主题")
    void topicRouting() {
        assertEquals(AgentMqConst.TOPIC_MEMORY_NOTE_UPDATE,
                MemoryOutboxRelay.topicOf(AgentConstants.MEMORY_TASK_NOTE_UPDATE));
        assertEquals(AgentMqConst.TOPIC_MEMORY_NOTE_UPDATE,
                MemoryOutboxRelay.topicOf(AgentConstants.MEMORY_TASK_NOTE_FORGET));
        assertEquals(AgentMqConst.TOPIC_MEMORY_DREAM,
                MemoryOutboxRelay.topicOf(AgentConstants.MEMORY_TASK_DREAM));
    }

    @Test
    @DisplayName("未知任务类型：抛出，由 Relay 按投递失败退避、超限置 FAILED")
    void unknownTopicRejected() {
        assertThrows(IllegalArgumentException.class, () -> MemoryOutboxRelay.topicOf("MEMORY_WHATEVER"));
    }
}
