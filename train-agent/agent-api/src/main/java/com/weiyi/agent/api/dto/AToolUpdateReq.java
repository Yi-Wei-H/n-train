package com.weiyi.agent.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 工具维护：只允许改说明与启停，其余列以代码注解为准。
 */
@Data
public class AToolUpdateReq {

    @NotNull(message = "工具 ID 不能为空")
    private Long id;

    @Size(max = 512, message = "说明不能超过 512 字")
    private String description;

    /** 状态：1 启用 2 停用；空=保持原值 */
    private Integer status;
}
