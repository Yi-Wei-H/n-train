package com.weiyi.agent.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 提示词单独保存：按 id 改正文，保存即产生新版本。
 * 名称、类型、所属节点不可改（节点提示词由节点保存维护，记忆与其他提示词由 SQL 新增）。
 */
@Data
public class APromptReq {

    @NotNull(message = "提示词 ID 不能为空")
    private Long id;

    @NotBlank(message = "system 提示词不能为空")
    private String systemPrompt;

    @NotBlank(message = "user 提示词不能为空")
    private String userPrompt;

    @Size(max = 255, message = "变更说明不能超过 255 字")
    private String remark;

    /** 操作人 ID：由管理端从登录上下文注入，前端不传 */
    private Long operatorId;
}
