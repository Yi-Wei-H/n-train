package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.AOperation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 确认单查询：用户的选择只看操作状态与原因码，不看对话记录；
 * 模型视图带车次、日期、区间与脱敏订单号，确认标识与快照原文不外泄。
 */
class OperationQueryToolsTest {

    private static final long USER = 7001L;
    private static final long CONV = 9001L;

    private static final String BUY_SNAPSHOT = "{\"trainCode\":\"G101\",\"fromStation\":\"VNP\",\"toStation\":\"NJH\","
            + "\"fromName\":\"北京南\",\"toName\":\"南京南\",\"rideDate\":\"2026-12-10\",\"seatType\":3,"
            + "\"passengerIds\":[55],\"passengerCount\":1,\"expectedAmount\":470.58}";
    private static final String REFUND_SNAPSHOT = "{\"orderId\":12,\"orderNo\":\"O253800645400350720\","
            + "\"itemIds\":[1,2],\"expectedRefundAmount\":100}";

    private OperationService operationService;
    private OperationQueryTools tools;

    @BeforeEach
    void setUp() {
        operationService = mock(OperationService.class);
        tools = new OperationQueryTools(operationService);
    }

    @Test
    @DisplayName("用户的选择按状态与原因码归位：待确认、已确认成功、用户取消、被取代、确认后未成功、失效")
    void userChoiceByStatus() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 2, 19, 0);
        assertEquals("等待用户在卡片上选择",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_PENDING, null, now.plusMinutes(3)), now));
        assertEquals("用户没有选择，确认单已失效",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_PENDING, null, now.minusMinutes(1)), now));
        assertEquals("用户已确认，已下单（待支付）",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_SUCCESS, null, null), now));
        assertEquals("用户已确认，但没有成功",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_FAILED, "BIZ_FAIL", null), now));
        assertEquals("用户已取消",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_CANCELLED, "USER_CANCELLED", null), now));
        assertEquals("被之后的新确认单取代，用户没有选择",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_CANCELLED, "OVERWRITTEN", null), now));
        assertEquals("用户已确认，但车票价格或余票已变化，没有下单",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_CANCELLED,
                        ToolResult.CODE_STOCK_CHANGED, null), now));
        assertEquals("用户没有选择，确认单已失效",
                OperationQueryTools.userChoice(operation(AgentConstants.OPERATION_STATUS_EXPIRED, null, null), now));
    }

    @Test
    @DisplayName("模型视图：购票写车次、日期、区间、人数，订单号脱敏；确认标识与快照原文不外泄")
    void buyView() {
        AOperation success = operation(AgentConstants.OPERATION_STATUS_SUCCESS, null, null);
        success.setBizNo("O253800645400350720");

        Map<String, Object> view = OperationQueryTools.view(success);

        assertEquals("购票", view.get("type"));
        assertEquals("G101 2026-12-10 北京南 → 南京南，1 人", view.get("target"));
        assertEquals("用户已确认，已下单（待支付）", view.get("userChoice"));
        assertEquals("O2****20", view.get("orderNo"));
        assertFalse(view.toString().contains("confirm-id-secret"));
        assertFalse(view.toString().contains("O253800645400350720"));
        assertFalse(view.toString().contains("summarySnapshot"));
    }

    @Test
    @DisplayName("模型视图：快照里带发车、到达时刻时显示出来，回答「我的车几点开」")
    void buyViewWithTimes() {
        AOperation withTimes = operation(AgentConstants.OPERATION_STATUS_SUCCESS, null, null);
        withTimes.setSummarySnapshot(BUY_SNAPSHOT.replace("\"seatType\":3",
                "\"seatType\":3,\"departureTime\":\"13:39\",\"arrivalTime\":\"17:06\""));

        assertEquals("G101 2026-12-10 北京南 13:39 → 南京南 17:06，1 人",
                OperationQueryTools.target(withTimes));
    }

    @Test
    @DisplayName("模型视图：退票写脱敏订单号与张数，成功为退款申请已受理")
    void refundView() {
        AOperation refund = operation(AgentConstants.OPERATION_STATUS_SUCCESS, null, null);
        refund.setType(AgentConstants.OPERATION_TYPE_REFUND);
        refund.setSummarySnapshot(REFUND_SNAPSHOT);

        Map<String, Object> view = OperationQueryTools.view(refund);

        assertEquals("退票", view.get("type"));
        assertEquals("订单 O2****20，退 2 张", view.get("target"));
        assertEquals("用户已确认，退款申请已受理", view.get("userChoice"));
    }

    @Test
    @DisplayName("工具返回：没有记录时明确说明；有记录时按新到旧给出，并指明 userChoice 的含义")
    void toolOutput() {
        when(operationService.listRecent(USER, CONV, OperationQueryTools.RECENT_LIMIT)).thenReturn(List.of());
        assertTrue(tools.listConfirmRecords(context()).contains("本会话还没有生成过确认单"));

        when(operationService.listRecent(USER, CONV, OperationQueryTools.RECENT_LIMIT)).thenReturn(List.of(
                operation(AgentConstants.OPERATION_STATUS_SUCCESS, null, null)));
        String result = tools.listConfirmRecords(context());
        assertTrue(result.contains("\"userChoice\":\"用户已确认，已下单（待支付）\""));
        assertTrue(result.contains("按时间从新到旧"));
    }

    private static ToolContext context() {
        return new ToolContext(Map.of(ToolContexts.KEY,
                new ToolExecutionContext(USER, CONV, "turn-1", "CHAT", null)));
    }

    /** 一张待确认的购票确认单（G101 北京南 → 南京南），时间字段按需覆盖 */
    private static AOperation operation(int status, String errorCode, LocalDateTime expiresAt) {
        AOperation operation = new AOperation();
        operation.setId(1L);
        operation.setUserId(USER);
        operation.setConversationId(CONV);
        operation.setType(AgentConstants.OPERATION_TYPE_BUY);
        operation.setConfirmId("confirm-id-secret");
        operation.setSummaryText("【购票确认】");
        operation.setSummarySnapshot(BUY_SNAPSHOT);
        operation.setStatus(status);
        operation.setErrorCode(errorCode);
        operation.setExpiresAt(expiresAt);
        operation.setCreatedAt(LocalDateTime.of(2026, 12, 2, 16, 29));
        return operation;
    }
}
