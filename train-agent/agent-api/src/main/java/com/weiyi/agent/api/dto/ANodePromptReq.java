package com.weiyi.agent.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 节点表单里同时提交的提示词：保存即产生新版本，历史版本只增不改。
 */
@Data
public class ANodePromptReq {

    @NotBlank(message = "system 提示词不能为空")
    private String systemPrompt;

    @NotBlank(message = "user 提示词不能为空")
    private String userPrompt;

    /** 变更说明 */
    @Size(max = 255, message = "变更说明不能超过 255 字")
    private String remark;
}
