package com.weiyi.agent.api.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 管理端记忆概览：开关状态 + 两份文档的更新时间（批量取，不回传文档正文） */
@Data
public class AUserMemoryOverviewDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long userId;

    /** 总开关：1开启 2关闭；没有设置行时由调用方按默认开启处理 */
    private Integer enabled;

    /** 记忆笔记最近一次更新时间，没有记录为 null */
    private LocalDateTime noteUpdatedAt;

    /** 记忆笔记是否有内容；没有记录为 null */
    private Boolean noteHasContent;

    /** 深记忆最近一次更新时间，没有记录为 null */
    private LocalDateTime deepUpdatedAt;

    /** 深记忆是否有内容；没有记录为 null */
    private Boolean deepHasContent;

    /** 设置版本 */
    private Integer version;
}
