package com.weiyi.agent.api.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 提示词行（管理端提示词列表）：节点的衍生表，nodeId 为空表示记忆或其他提示词。
 * 没有状态与内置回落：是否生效跟随节点状态。
 */
@Data
public class APromptDTO {

    private Long id;

    /** 节点 ID；记忆与其他提示词为空 */
    private Long nodeId;

    /** 名称：节点提示词冗余节点名称；记忆与其他提示词用代码里的场景名 */
    private String name;

    /** 提示词类型：1 路由 2 业务 3 记忆 4 其他 */
    private Integer promptType;

    private String systemPrompt;

    private String userPrompt;

    private Integer version;

    /** 最近一次变更说明 */
    private String remark;

    private LocalDateTime updatedAt;
}
