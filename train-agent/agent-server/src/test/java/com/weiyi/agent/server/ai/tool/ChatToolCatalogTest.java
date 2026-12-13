package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.business.api.api.TicketQueryApi;
import com.weiyi.member.api.api.OrderBizApi;
import com.weiyi.member.api.api.PassengerApi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;

import java.util.Arrays;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class ChatToolCatalogTest {

    private final ChatToolCatalog catalog = new ChatToolCatalog(
            new TicketQueryTools(mock(TicketQueryApi.class), mock(ToolRefManager.class), mock(WorkMemoryStore.class)),
            new PassengerTools(mock(PassengerApi.class), mock(ToolRefManager.class)),
            new PrepareTools(mock(TicketQueryApi.class), mock(PassengerApi.class), mock(OrderBizApi.class),
                    mock(ToolRefManager.class), mock(WorkMemoryStore.class), mock(OperationService.class),
                    new AgentProperties()),
            new OrderQueryTools(mock(OrderBizApi.class), mock(ToolRefManager.class)),
            new OperationQueryTools(mock(OperationService.class)));

    @Test
    @DisplayName("对话工具目录包含 8 个业务工具且不含记忆工具，按节点白名单精确过滤")
    void filtersToolsByNodeWhitelist() {
        assertEquals(8, catalog.availableToolNames().size());
        assertFalse(catalog.availableToolNames().contains("readMemoryNote"));
        assertFalse(catalog.availableToolNames().contains("writeDeepMemory"));

        ToolCallback[] selected = catalog.selectCallbacks(Set.of("queryStations", "prepareBuy", "readMemoryNote"));
        assertEquals(2, selected.length);
        assertTrue(Arrays.stream(selected).anyMatch(c -> "queryStations".equals(c.getToolDefinition().name())));
        assertTrue(Arrays.stream(selected).anyMatch(c -> "prepareBuy".equals(c.getToolDefinition().name())));
    }
}
