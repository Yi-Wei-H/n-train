package com.weiyi.agent.server.constant;

import java.util.Set;

/**
 * 工具组与可挂白名单（代码常量，不入库）：
 * 组 code 与 {@code @ToolMeta(group = ToolGroup.XXX)} 一致，组的中文名在前端按 code 展示。
 * 可挂用白名单：新组默认不可挂，忘记配置的失败方向是「勾不到」，不是「把记忆工具放出去」。
 */
public final class ToolGroups {

    private ToolGroups() {
    }

    /** 票务查询 */
    public static final String TICKET_QUERY = "ticket_query";

    /** 乘车人 */
    public static final String PASSENGER = "passenger";

    /** 订单 */
    public static final String ORDER = "order";

    /** 确认单 */
    public static final String OPERATION = "operation";

    /** 购票 */
    public static final String TICKET_BUY = "ticket_buy";

    /** 退票 */
    public static final String TICKET_REFUND = "ticket_refund";

    /** 记忆（记忆 AI 专用，不挂对话节点） */
    public static final String MEMORY = "memory";

    /** 可挂到对话节点的工具组白名单 */
    public static final Set<String> MOUNTABLE_GROUPS = Set.of(
            TICKET_QUERY, PASSENGER, ORDER, OPERATION, TICKET_BUY, TICKET_REFUND);

    /** 受保护节点：不可删、不可停用、不可改标识 */
    public static final Set<String> PROTECTED_NODE_KEYS = Set.of("root", "chat");

    /** 兜底节点标识 */
    public static final String NODE_CHAT = "chat";

    /** 根节点标识 */
    public static final String NODE_ROOT = "root";

    public static boolean isMountableGroup(String group) {
        return group != null && MOUNTABLE_GROUPS.contains(group);
    }

    public static boolean isProtectedNode(String nodeKey) {
        return nodeKey != null && PROTECTED_NODE_KEYS.contains(nodeKey);
    }
}
