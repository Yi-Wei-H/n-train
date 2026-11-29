package com.weiyi.agent.api.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 管理端记忆文档视图：正文 + 元信息（管理端只读，不含版本等内部值） */
@Data
public class AUserMemoryDocDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 正文 md，空文档为空串 */
    private String content;

    /** 最近一次更新时间，没有记录为 null */
    private LocalDateTime updatedAt;

    /** 深记忆最近一次 dream 整理时间；记忆笔记没有此字段，恒为 null */
    private LocalDateTime lastDreamAt;
}
