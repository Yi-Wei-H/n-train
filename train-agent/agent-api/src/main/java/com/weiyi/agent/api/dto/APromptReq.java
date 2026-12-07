package com.weiyi.agent.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 提示词单独保存（用于标题生成、记忆任务这类未挂节点的场景）。
 */
@Data
public class APromptReq {

    /** 空=新增 */
    private Long id;

    @NotBlank(message = "提示词标识不能为空")
    @Size(max = 64, message = "提示词标识不能超过 64 字")
    private String promptKey;

    @NotBlank(message = "场景名称不能为空")
    @Size(max = 64, message = "场景名称不能超过 64 字")
    private String sceneName;

    @NotBlank(message = "system 提示词不能为空")
    private String systemPrompt;

    @NotBlank(message = "user 提示词不能为空")
    private String userPrompt;

    /** 状态：1 生效 2 停用；新增空=生效 */
    private Integer status;

    @Size(max = 255, message = "变更说明不能超过 255 字")
    private String remark;
}
