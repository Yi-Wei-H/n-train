package com.weiyi.agent.api.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 节点树节点（管理端树形表格）：children 为空表示叶子。
 * 节点不含确认协议——确认协议由确认流程里的 a_ai_operation.type 承担，配置层不存。
 */
@Data
public class ANodeTreeDTO {

    private Long id;

    private Long parentId;

    private String nodeKey;

    private String nodeName;

    /** 节点类型：1 路由 2 业务 */
    private Integer nodeType;

    private String promptKey;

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

    /** 是否受保护节点（root / chat），受保护节点不可删、不可停用、不可改标识 */
    private Boolean builtin;

    /** 已挂载的工具名 */
    private List<String> toolNames = new ArrayList<>();

    /** 提示词生效来源，如「库内 v3」「内置」 */
    private String promptSource;

    /** 库内提示词版本；未入库为空 */
    private Integer promptVersion;

    private List<ANodeTreeDTO> children = new ArrayList<>();
}
