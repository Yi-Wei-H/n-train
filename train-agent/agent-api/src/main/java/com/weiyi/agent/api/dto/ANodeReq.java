package com.weiyi.agent.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 节点保存请求：节点、工具勾选、提示词同一请求提交，服务端一个事务落库。
 */
@Data
public class ANodeReq {

    /** 空=新增 */
    private Long id;

    /** 上级节点 ID；0 为根 */
    private Long parentId;

    @NotBlank(message = "节点标识不能为空")
    @Size(max = 32, message = "节点标识不能超过 32 字")
    private String nodeKey;

    @NotBlank(message = "节点名称不能为空")
    @Size(max = 64, message = "节点名称不能超过 64 字")
    private String nodeName;

    /** 节点类型：1 路由 2 业务；新增空=2 */
    private Integer nodeType;

    /** 提示词标识；路由节点用 intent-router */
    @Size(max = 64, message = "提示词标识不能超过 64 字")
    private String promptKey;

    /** 节点说明：非空时进入上级路由提示词，业务节点必填 */
    @Size(max = 255, message = "节点说明不能超过 255 字")
    private String description;

    /** 强制切换词，逗号分隔；更新传空即清空 */
    @Size(max = 255, message = "强制切换词不能超过 255 字")
    private String triggerWords;

    /** 是否注入长期记忆：1 是 0 否；新增空=0 */
    private Integer injectMemory;

    /** FSM 状态（过渡字段） */
    @Size(max = 32, message = "FSM 状态不能超过 32 字")
    private String fsmState;

    /** 排序号；空=0 */
    private Integer sortNo;

    /** 状态：1 启用 2 停用；新增空=启用 */
    private Integer status;

    /** 本节点挂载的工具名（全量快照，传空=清空挂载） */
    private List<String> toolNames;

    /** 同时保存本节点提示词；为空表示只改节点不动提示词 */
    private ANodePromptReq prompt;
}
