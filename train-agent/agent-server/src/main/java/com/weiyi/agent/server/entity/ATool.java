package com.weiyi.agent.server.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 工具注册表：启动对账按代码注解覆盖事实列，后台只改 description 与 status。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("a_tool")
public class ATool extends BaseTimeEntity {

    /** 工具名，对应代码 @Tool 方法名 */
    private String toolName;

    /** 工具组编码（ToolGroup 枚举） */
    private String toolGroup;

    /** 显示名称 */
    private String displayName;

    /** 后台说明；本表唯一可编辑的文字列，更新传空即清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /** 读写级别：1 只读 2 写 */
    private Integer riskLevel;

    /** 代码中是否已无此工具：1 是 0 否 */
    private Integer missing;

    /** 排序号 */
    private Integer sortNo;

    /** 状态：1 启用 2 停用 */
    private Integer status;
}
