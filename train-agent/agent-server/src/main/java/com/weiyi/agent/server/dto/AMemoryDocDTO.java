package com.weiyi.agent.server.dto;

import lombok.Data;

import java.time.LocalDateTime;

/** 一份记忆文档（深记忆或记忆笔记）的当前内容与版本；元数据只在管理页展示，不注入提示词 */
@Data
public class AMemoryDocDTO {

    /** 文档全文（Markdown），空串表示没有内容 */
    private String content;

    /** 乐观锁版本：编辑时原样带回，冲突提示刷新；没有记录时为 0 */
    private Integer version;

    /** 该文档的字符上限，编辑框据此提示 */
    private Integer maxLength;

    private LocalDateTime updatedAt;

    /** 最近一次 dream 成功时间（仅深记忆有） */
    private LocalDateTime lastDreamAt;
}
