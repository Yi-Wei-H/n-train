package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 提示词：一个场景一行，库内版本覆盖代码内置版本。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("a_prompt")
public class APrompt extends BaseTimeEntity {

    /** 提示词标识（全局唯一） */
    private String promptKey;

    /** 场景名称 */
    private String sceneName;

    /** system 提示词正文 */
    private String systemPrompt;

    /** user 提示词正文 */
    private String userPrompt;

    /** 版本号 */
    private Integer version;

    /** 状态：1 生效 2 停用 */
    private Integer status;

    /** 变更说明；更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;

    @TableLogic
    private Integer deleted;
}
