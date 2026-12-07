package com.weiyi.agent.api.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 提示词行（管理端提示词列表）：库内为空时该场景走代码内置模板。
 */
@Data
public class APromptDTO {

    private Long id;

    private String promptKey;

    private String sceneName;

    private String systemPrompt;

    private String userPrompt;

    private Integer version;

    /** 状态：1 生效 2 停用（回落代码内置） */
    private Integer status;

    /** 变更说明 */
    private String remark;

    private LocalDateTime updatedAt;
}
