package com.weiyi.agent.api.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 工具注册表行（管理端工具库）：mountable 由工具组是否在白名单推导，不落库。
 */
@Data
public class AToolDTO {

    private Long id;

    /** 工具名，对应代码 @Tool 方法名 */
    private String toolName;

    /** 工具组编码（ToolGroup 枚举） */
    private String toolGroup;

    /** 工具组中文名称（ToolGroup 枚举） */
    private String groupName;

    private String displayName;

    /** 后台说明，本表唯一可编辑的文字列 */
    private String description;

    /** 读写级别：1 只读 2 写 */
    private Integer riskLevel;

    /** 代码中是否已无此工具：1 是 0 否 */
    private Integer missing;

    private Integer sortNo;

    /** 状态：1 启用 2 停用 */
    private Integer status;

    /** 是否可挂到对话节点（推导：工具组在白名单内且未缺失） */
    private Boolean mountable;

    /** 当前挂在哪些节点（node_key） */
    private List<String> nodeKeys = new ArrayList<>();
}
