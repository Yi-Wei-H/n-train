package com.weiyi.agent.server.mq;

import lombok.Data;

import java.io.Serializable;

/**
 * 记忆任务事件（Outbox → MQ）：只携带最小定位数据，消费端按 userId 回查已落库内容。
 * 记忆任务定位数据只按用户和消息 id，不依赖会话指针。
 */
@Data
public class MemoryTaskEvent implements Serializable {

    /** Outbox 行 id（消费完成回写状态的定位键） */
    private Long outboxId;

    /** 任务请求标识（任务前缀 + 触发消息 id，Outbox 唯一键成分，日志定位用） */
    private String requestId;

    private Long userId;

    /** 触发任务的消息所属会话（dream 任务为其最新消息所在会话）；只用于关联用量流水 */
    private Long conversationId;

    /** 触发任务的消息 id：笔记更新为触发的那一轮，dream 为该用户最新一条可分析的用户轮 */
    private Long messageId;

    /** 任务类型：MEMORY_NOTE_UPDATE / MEMORY_NOTE_FORGET / MEMORY_DREAM */
    private String taskType;

    /** 入队时记忆纪元，消费与写入前比对，不一致则任务作废 */
    private Integer memoryEpoch;
}
