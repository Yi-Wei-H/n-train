package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 对话节点树：parent_id=0 为根。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("a_node")
public class ANode extends BaseTimeEntity {

    /** 上级节点 ID；0 为根 */
    private Long parentId;

    /** 祖先节点 ID 链（逗号分隔） */
    private String ancestors;

    /** 节点标识（全局唯一） */
    private String nodeKey;

    /** 节点名称 */
    private String nodeName;

    /** 节点类型：1 路由 2 业务 */
    private Integer nodeType;

    /** 提示词标识（a_prompt.prompt_key）；更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String promptKey;

    /** 节点说明；更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /** 强制切换词（逗号分隔）；更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String triggerWords;

    /** 是否注入长期记忆：1 是 0 否 */
    private Integer injectMemory;

    /** FSM 状态（过渡字段）；更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String fsmState;

    /** 排序号 */
    private Integer sortNo;

    /** 状态：1 启用 2 停用 */
    private Integer status;

    @TableLogic
    private Integer deleted;
}
