package com.weiyi.agent.server.constant;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工具组枚举（代码常量，不入库）：
 * 统一收口组 code、中文名与可挂白名单。可挂用白名单：新组默认不可挂，
 * 忘记配置时只能「勾不到」，不会把记忆工具放给对话节点。
 */
public enum ToolGroup {

    TICKET_QUERY("ticket_query", "票务查询", true),
    PASSENGER("passenger", "乘车人", true),
    ORDER("order", "订单", true),
    OPERATION("operation", "确认单", true),
    TICKET_BUY("ticket_buy", "购票", true),
    TICKET_REFUND("ticket_refund", "退票", true),
    MEMORY("memory", "AI记忆", false);

    private static final Map<String, ToolGroup> BY_CODE = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(ToolGroup::code, Function.identity()));

    /** 可挂到对话节点的工具组编码白名单 */
    public static final Set<String> MOUNTABLE_GROUPS = Arrays.stream(values())
            .filter(ToolGroup::mountable)
            .map(ToolGroup::code)
            .collect(Collectors.toUnmodifiableSet());

    private final String code;
    private final String label;
    private final boolean mountable;

    ToolGroup(String code, String label, boolean mountable) {
        this.code = code;
        this.label = label;
        this.mountable = mountable;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public boolean mountable() {
        return mountable;
    }

    public static ToolGroup fromCode(String code) {
        return code == null ? null : BY_CODE.get(code);
    }

    public static boolean isMountableGroup(String code) {
        return code != null && MOUNTABLE_GROUPS.contains(code);
    }

    public static String labelOf(String code) {
        ToolGroup group = fromCode(code);
        return group != null ? group.label() : code;
    }
}
