package com.weiyi.agent.server.dto;

import lombok.Data;

/** dream 扫描的候选账户：按账户聚合出的一行，只在服务端内部使用 */
@Data
public class ADreamCandidateDTO {

    private Long userId;

    /** dream 位置以后可分析的用户轮数 */
    private Long newRounds;

    /** 最新一条可分析用户轮的消息 id，dream 任务以它作 requestId */
    private Long lastMessageId;

    /** 最新一条可分析用户轮所在的会话，只用于关联用量流水 */
    private Long conversationId;

    /** 任务入队用的记忆纪元；账户还没有设置行时为 0 */
    private Integer memoryEpoch;
}
