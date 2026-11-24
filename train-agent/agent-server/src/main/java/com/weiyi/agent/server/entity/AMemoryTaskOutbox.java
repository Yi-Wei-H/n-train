package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 记忆任务 Outbox：笔记更新任务与消息落库同本地事务提交，dream 任务由定时扫描提交；
 * Relay 投递 MQ（失败退避重试），消费幂等。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("a_memory_task_outbox")
public class AMemoryTaskOutbox extends BaseTimeEntity {

    /** 账户，Consumer 使用并再次校验 */
    private Long userId;

    /** 触发任务的消息所属会话（dream 任务为该用户最新消息所在会话） */
    private Long conversationId;

    /** 任务前缀 + 触发消息 id；与 task_type 组成唯一键防重复入队 */
    private String requestId;

    /** 任务类型：MEMORY_NOTE_UPDATE / MEMORY_NOTE_FORGET / MEMORY_DREAM */
    private String taskType;

    /** 入队时记忆纪元，消费与写入前比对，不一致则任务作废 */
    private Integer memoryEpoch;

    /** 最小任务数据 JSON（消息 id），消费端按 userId 回查已落库内容 */
    private String payload;

    /** 状态：0待投递 1已投递 2已消费 3失败 */
    private Integer status;

    /** 投递尝试次数 */
    private Integer attempts;

    /** 下次重试时间（退避） */
    private java.time.LocalDateTime nextRetryAt;
}
