package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.ToolConstants;
import com.weiyi.business.api.api.TicketQueryApi;
import com.weiyi.member.api.api.OrderBizApi;
import com.weiyi.member.api.api.PassengerApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 同一轮只许预检一段：本轮已有另一段的预检成功时直接拒绝，不复检、不写入；
 * 同一段重新预检、跨轮的新预检、没有待确认单时照常进入复检。
 */
class PrepareToolsTest {

    private static final long USER = 7001L;
    private static final long CONV = 9001L;

    private static final String LIST = "list-1";
    private static final String GO = "ticket-go";
    private static final String BACK = "ticket-back";
    private static final String GO_LEG = "G101|2026-12-10|VNP|NJH";
    private static final String BACK_LEG = "G102|2026-12-10|NJH|VNP";

    private TicketQueryApi ticketQueryApi;
    private OperationService operationService;
    private WorkMemoryStore memoryStore;
    private PrepareTools prepareTools;
    private WorkMemory memory;

    @BeforeEach
    void setUp() {
        ticketQueryApi = mock(TicketQueryApi.class);
        operationService = mock(OperationService.class);
        memoryStore = mock(WorkMemoryStore.class);
        memory = new WorkMemory();
        when(memoryStore.getMemory(CONV)).thenReturn(memory);
        ToolRefManager refManager = mock(ToolRefManager.class);
        when(refManager.resolve(CONV, USER, LIST, ToolConstants.REF_KIND_LIST)).thenReturn(Map.of());
        when(refManager.resolve(CONV, USER, GO, ToolConstants.REF_KIND_TICKET))
                .thenReturn(ticket("G101", "VNP", "NJH"));
        when(refManager.resolve(CONV, USER, BACK, ToolConstants.REF_KIND_TICKET))
                .thenReturn(ticket("G102", "NJH", "VNP"));
        prepareTools = new PrepareTools(ticketQueryApi, mock(PassengerApi.class), mock(OrderBizApi.class),
                refManager, memoryStore, operationService, new AgentProperties());
        // 复检一律失败：回复里出现"余票复核失败"就说明没被同轮拦截挡住、走到了复检
        when(ticketQueryApi.queryTicketDetail(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("下游不可用"));
    }

    @Test
    @DisplayName("同一轮里为另一段预检：直接拒绝，不复检、不落待确认单")
    void otherLegInSameTurnRejected() {
        pendingOf("turn-1", BACK_LEG);

        String result = prepareTools.prepareBuy(LIST, GO, 3, List.of("p-1"), context("turn-1"));

        assertTrue(result.contains("\"code\":\"STATE_INVALID\""));
        assertTrue(result.contains("本轮已经为另一段行程生成过确认单"));
        verify(ticketQueryApi, never()).queryTicketDetail(any(), any(), any(), any());
        verify(operationService, never()).createPending(any(), any(), anyInt(), any(), any());
        verify(memoryStore, never()).setPendingConfirm(any(), any());
    }

    @Test
    @DisplayName("同一轮里为同一段重新预检：放行（换席别重出确认信息）")
    void sameLegInSameTurnAllowed() {
        pendingOf("turn-1", GO_LEG);

        assertTrue(prepareTools.prepareBuy(LIST, GO, 3, List.of("p-1"), context("turn-1"))
                .contains("余票复核失败"));
    }

    @Test
    @DisplayName("跨轮的新预检：放行，仍按原规则覆盖旧的待确认单")
    void laterTurnAllowed() {
        pendingOf("turn-1", BACK_LEG);

        assertTrue(prepareTools.prepareBuy(LIST, GO, 3, List.of("p-1"), context("turn-2"))
                .contains("余票复核失败"));
    }

    @Test
    @DisplayName("没有待确认单：放行")
    void noPendingAllowed() {
        assertTrue(prepareTools.prepareBuy(LIST, GO, 3, List.of("p-1"), context("turn-1"))
                .contains("余票复核失败"));
    }

    private void pendingOf(String turnToken, String legKey) {
        WorkMemory.PendingConfirm pending = new WorkMemory.PendingConfirm();
        pending.setTurnToken(turnToken);
        pending.setLegKey(legKey);
        memory.setPendingConfirm(pending);
    }

    private static ToolContext context(String turnId) {
        return new ToolContext(Map.of(ToolContexts.KEY,
                new ToolExecutionContext(USER, CONV, turnId, "BUY_AGENT", "WAIT_CONFIRM")));
    }

    private static Map<String, Object> ticket(String train, String from, String to) {
        return Map.of("trainCode", train, "fromStation", from, "toStation", to,
                "fromName", "甲", "toName", "乙", "rideDate", "2026-12-10");
    }
}
