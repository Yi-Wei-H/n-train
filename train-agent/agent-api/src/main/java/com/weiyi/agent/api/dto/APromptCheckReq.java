package com.weiyi.agent.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 提示词校验与样例预览请求。
 */
@Data
public class APromptCheckReq {

    /** 提示词 ID（独立编辑或编辑已有节点时可传） */
    private Long promptId;

    /** 节点标识（节点弹窗中当前输入的 nodeKey，便于修改标识或新增节点时实时校验） */
    private String nodeKey;

    /** 提示词类型：1 路由 2 业务 3 记忆 4 其他 */
    private Integer promptType;

    @NotBlank(message = "system 提示词不能为空")
    private String systemPrompt;

    @NotBlank(message = "user 提示词不能为空")
    private String userPrompt;
}
