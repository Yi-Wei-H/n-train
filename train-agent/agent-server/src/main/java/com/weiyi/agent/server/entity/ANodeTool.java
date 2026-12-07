package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 节点工具挂载关系：一行表示一个节点允许调用一个工具（表无 updated_at，不继承 BaseTimeEntity）。
 */
@Data
@TableName("a_node_tool")
public class ANodeTool implements Serializable {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 节点 ID（a_node.id） */
    private Long nodeId;

    /** 工具名（a_tool.tool_name） */
    private String toolName;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
