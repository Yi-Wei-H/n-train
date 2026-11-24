package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 记忆笔记（DDL 真相源 sql/agent/01_schema.sql）：每账户一行，一篇 md 记近期可能需要的事与待验证的事，
 * 也是深记忆的候选。属于账户不属于会话，会话归档不影响。
 * note_covered_id 为笔记整理位置：记忆任务只读 id 大于它且 memory_allowed = 1 的消息，只前进不回退。
 */
@Data
@TableName("a_memory_note")
public class AMemoryNote implements Serializable {

    /** 属主用户 id（主键，应用赋值） */
    @TableId(value = "user_id", type = IdType.INPUT)
    private Long userId;

    /** 记忆笔记 md：每条带记录时间、状态、依据 */
    private String content;

    /** 笔记已整理到的消息 id（指针），空=尚未整理过 */
    private Long noteCoveredId;

    /** 可分析且未触发的用户轮数：随消息落库加一，达到更新轮数并入队后清零 */
    private Integer pendingRounds;

    /** 乐观锁版本，记忆任务与用户编辑防旧写 */
    private Integer version;

    /** 逻辑删除：仅注销数据清理置 1 */
    @TableLogic
    private Integer deleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
