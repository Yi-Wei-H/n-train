package com.weiyi.agent.api.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 节点树节点（管理端树形表格）：children 为空表示叶子。
 * 提示词挂在 a_prompt.node_id 上，节点自身不存提示词标识；没有受保护节点，也没有内置回落。
 */
@Data
public class ANodeTreeDTO {

    private Long id;

    private Long parentId;

    private String nodeKey;

    private String nodeName;

    /** 节点类型：1 路由 2 业务 */
    private Integer nodeType;

    /** 节点说明；非空时进入上级路由提示词 */
    private String description;

    private String triggerWords;

    /** 是否注入长期记忆：1 是 0 否 */
    private Integer injectMemory;

    /** FSM 状态；过渡字段，04 退役 */
    private String fsmState;

    private Integer sortNo;

    /** 状态：1 启用 2 停用 */
    private Integer status;

    /** 已挂载的工具名 */
    private List<String> toolNames = new ArrayList<>();

    /** 提示词 ID；节点没有提示词行时为空（迁移遗留，正常不会有） */
    private Long promptId;

    /** 提示词版本号 */
    private Integer promptVersion;

    private List<ANodeTreeDTO> children = new ArrayList<>();
}
