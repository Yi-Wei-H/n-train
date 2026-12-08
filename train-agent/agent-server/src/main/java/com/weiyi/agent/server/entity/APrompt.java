package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 提示词：节点的衍生表，与节点同一生命周期（无状态、不做逻辑删除，节点删除时物理删除）。
 * 记忆与其他提示词不属于任何节点，由代码按 name 查询、SQL 手工新增。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("a_prompt")
public class APrompt extends BaseTimeEntity {

    /** 节点 ID；记忆与其他提示词为空 */
    private Long nodeId;

    /** 名称：节点提示词冗余节点名称；记忆与其他提示词用代码里的场景名 */
    private String name;

    /** 提示词类型：1 路由 2 业务 3 记忆 4 其他 */
    private Integer promptType;

    /** system 提示词正文 */
    private String systemPrompt;

    /** user 提示词正文 */
    private String userPrompt;

    /** 版本号 */
    private Integer version;

    /** 最近一次变更说明；更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
