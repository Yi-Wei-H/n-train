package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.AOperation;
import com.weiyi.agent.server.service.conversation.AMessageService;
import com.weiyi.agent.server.service.memory.MemoryService;
import com.weiyi.business.api.api.TicketQueryApi;
import com.weiyi.member.api.api.OrderBizApi;
import com.weiyi.member.api.api.PassengerApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 确认链路的用户取消：作废待确认单、清镜像，回填的文案带上是哪一段行程，并落一条系统构建的 assistant 行。
 */
class ExecuteServiceTest {

    private static final long USER = 7001L;
    private static final long CONV = 9001L;

    private OperationService operationService;
    private WorkMemoryStore memoryStore;
    private AMessageService messageService;
    private ExecuteService executeService;

    @BeforeEach
    void setUp() {
        operationService = mock(OperationService.class);
        memoryStore = mock(WorkMemoryStore.class);
        messageService = mock(AMessageService.class);
        MemoryService memoryService = mock(MemoryService.class);
        when(memoryService.enabled(USER)).thenReturn(true);
        when(messageService.create(any())).thenReturn(1L);
        executeService = new ExecuteService(mock(TicketQueryApi.class), mock(PassengerApi.class),
                mock(OrderBizApi.class), operationService, memoryStore, messageService, memoryService);
    }

    @Test
    @DisplayName("用户取消：文案带车次、日期、区间；作废待确认单并清镜像")
    void cancelRecordsWhichLeg() {
        AOperation operation = new AOperation();
        operation.setId(1L);
        operation.setType(AgentConstants.OPERATION_TYPE_BUY);
        operation.setSummarySnapshot("{\"trainCode\":\"G102\",\"fromStation\":\"NJH\",\"toStation\":\"VNP\","
                + "\"fromName\":\"南京南\",\"toName\":\"北京南\",\"rideDate\":\"2026-12-10\",\"seatType\":3,"
                + "\"passengerIds\":[55],\"passengerCount\":1}");
        when(operationService.loadPendingByConversation(USER, CONV)).thenReturn(operation);

        ToolResult result = executeService.confirm(CONV, USER, false);

        assertTrue(result.isOk());
        assertEquals("已取消确认信息：G102 2026-12-10 南京南 → 北京南。", result.getDisplayMessage());
        verify(operationService).cancel(1L, "USER_CANCELLED");
        verify(memoryStore).setPendingConfirm(CONV, null);
        verify(messageService).create(any());
    }
}
