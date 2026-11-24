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
 * 深记忆（DDL 真相源 sql/agent/01_schema.sql）：每账户一行，一篇 md 记人物画像与确定的事（含近期已确定的变化）。
 * 仅 dream 可写，会话过程中不更新。dream_covered_id 为 dream 整理位置，与笔记位置各自独立。
 */
@Data
@TableName("a_user_memory_deep")
public class AUserMemoryDeep implements Serializable {

    /** 属主用户 id（主键，应用赋值） */
    @TableId(value = "user_id", type = IdType.INPUT)
    private Long userId;

    /** 深记忆 md：人物画像 + 确定的事，不出现不确定的内容 */
    private String content;

    /** dream 已整理到的消息 id（指针），空=尚未整理过 */
    private Long dreamCoveredId;

    /** 上次 dream 成功时间（同一账户两次 dream 最小间隔的计时锚点） */
    private LocalDateTime lastDreamAt;

    /** 最近一次写入深记忆的记忆 AI 模型，可与聊天模型不同 */
    private Long dreamModelId;

    /** 乐观锁版本，dream 与用户编辑防旧写 */
    private Integer version;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
