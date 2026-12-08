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
 * 提示词历史版本：只增不改，回滚是用旧内容生成一个新版本（表无 updated_at，不继承 BaseTimeEntity）。
 */
@Data
@TableName("a_prompt_version")
public class APromptVersion implements Serializable {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 提示词 ID（a_prompt.id） */
    private Long promptId;

    /** 版本号 */
    private Integer version;

    /** system 提示词正文 */
    private String systemPrompt;

    /** user 提示词正文 */
    private String userPrompt;

    /** 操作人 ID */
    private Long operatorId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
