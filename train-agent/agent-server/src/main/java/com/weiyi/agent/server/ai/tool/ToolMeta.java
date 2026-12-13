package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.constant.ToolGroup;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 工具元信息声明（标在 {@code @Tool} 方法上）：启动对账据此同步 {@code a_tool} 的事实列。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ToolMeta {

    /** 后台显示名称 */
    String displayName();

    /** 所属工具组 */
    ToolGroup group();

    /** 读写级别：1 只读 / 2 写 */
    int riskLevel() default 1;

    /** 排序号 */
    int sortNo() default 0;
}
