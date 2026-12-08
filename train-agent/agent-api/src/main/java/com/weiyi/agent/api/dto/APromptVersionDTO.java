package com.weiyi.agent.api.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 提示词历史版本行（管理端历史列表与回滚预览）：历史只增不改，回滚是用旧正文生成新版本。
 */
@Data
public class APromptVersionDTO {

    private Long id;

    private Long promptId;

    /** 版本号 */
    private Integer version;

    private String systemPrompt;

    private String userPrompt;

    /** 操作人 ID；种子写入的版本为空 */
    private Long operatorId;

    private LocalDateTime createdAt;
}
