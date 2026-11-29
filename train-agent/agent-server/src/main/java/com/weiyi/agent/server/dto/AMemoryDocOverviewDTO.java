package com.weiyi.agent.server.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理端记忆文档概览的一行（深记忆或记忆笔记各一次批量查询）：只取更新时间与「是否有内容」，
 * 不回传正文——管理端列表一页几十个用户，正文可能上千字，拉全文只用时间戳是浪费。
 * 只在服务端内部使用。
 */
@Data
public class AMemoryDocOverviewDTO {

    private Long userId;

    private LocalDateTime updatedAt;

    /** 正文是否非空，与详情页「有内容 / 空」同一口径 */
    private Boolean hasContent;
}
