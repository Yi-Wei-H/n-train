package com.weiyi.agent.server.ai.tool;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 对话工具目录：把业务工具 bean 拆解到方法级 {@link ToolCallback}，供对话节点按挂载工具名过滤注册。
 * 记忆工具（{@code MemoryNoteTools} / {@code DeepMemoryTools}）与 {@code ExecuteService} 不在此注册，
 * 对话模型永远不可见。
 */
@Slf4j
@Component
public class ChatToolCatalog {

    private final Map<String, ToolCallback> callbacksByName;

    public ChatToolCatalog(TicketQueryTools ticketQueryTools,
                           PassengerTools passengerTools,
                           PrepareTools prepareTools,
                           OrderQueryTools orderQueryTools,
                           OperationQueryTools operationQueryTools) {
        ToolCallback[] all = ToolCallbacks.from(
                ticketQueryTools, passengerTools, prepareTools, orderQueryTools, operationQueryTools);
        Map<String, ToolCallback> map = new LinkedHashMap<>();
        for (ToolCallback callback : all) {
            String name = callback.getToolDefinition().name();
            map.put(name, callback);
        }
        this.callbacksByName = Collections.unmodifiableMap(map);
        log.info("[orch] 对话工具目录已就绪：{}", map.keySet());
    }

    /** 按允许工具名集合筛选 {@link ToolCallback} 数组，顺序与工具目录一致 */
    public ToolCallback[] selectCallbacks(Set<String> allowedToolNames) {
        if (allowedToolNames == null || allowedToolNames.isEmpty()) {
            return new ToolCallback[0];
        }
        List<ToolCallback> selected = new ArrayList<>();
        for (Map.Entry<String, ToolCallback> entry : callbacksByName.entrySet()) {
            if (allowedToolNames.contains(entry.getKey())) {
                selected.add(entry.getValue());
            }
        }
        return selected.toArray(ToolCallback[]::new);
    }

    public Set<String> availableToolNames() {
        return callbacksByName.keySet();
    }
}
