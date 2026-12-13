package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.ToolConstants;
import com.weiyi.agent.server.constant.ToolGroup;
import com.weiyi.agent.server.entity.AOperation;
import com.weiyi.common.core.util.JacksonUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 确认单只读工具（CHAT / BUY_AGENT 分支白名单）：查本会话最近生成过的确认单，以及用户在卡片上对每张的选择。
 * 预检之后模型原先只能凭自己上一轮的叙述推断用户买没买，分不清真卡片和自己手打的确认文字；
 * 这里以 a_ai_operation 的状态为准。真实 operationId、confirmId、完整订单号、乘车人姓名都不进模型。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OperationQueryTools {

    /** 至多回看的确认单数：一趟往返加几次改签足够，更早的对判断当前行程没有帮助 */
    static final int RECENT_LIMIT = 5;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final tools.jackson.core.type.TypeReference<LinkedHashMap<String, Object>> SNAPSHOT_TYPE =
            new tools.jackson.core.type.TypeReference<>() {
            };

    private final OperationService operationService;

    @Tool(name = "listConfirmRecords",
            description = "查询本会话最近生成过的确认单（购票/退票），以及用户在卡片上对每张确认单的选择："
                    + "等待用户选择、已确认并成功、用户已取消、用户没有选择等。"
                    + "回答用户是否已下单、某段行程办到哪一步之前先调用它，以查询结果为准，不凭对话记录推断")
    @ToolMeta(displayName = "确认单查询", group = ToolGroup.OPERATION, riskLevel = 1, sortNo = 6)
    public String listConfirmRecords(ToolContext toolContext) {
        ToolExecutionContext ctx = ToolContexts.from(toolContext);
        List<AOperation> records = operationService.listRecent(ctx.userId(), ctx.conversationId(), RECENT_LIMIT);
        log.info("[tool] listConfirmRecords userId={} conversationId={} count={}",
                ctx.userId(), ctx.conversationId(), records.size());
        if (records.isEmpty()) {
            return ToolResult.ok(List.of(), "本会话还没有生成过确认单").render();
        }
        List<Map<String, Object>> items = records.stream().map(OperationQueryTools::view).toList();
        return ToolResult.ok(items, "共 " + items.size() + " 条确认单，按时间从新到旧；"
                + "userChoice 是用户在卡片上的实际选择").render();
    }

    /** 模型视图：类型、确认对象、用户的选择、脱敏订单号、生成时间；内部标识与快照原文不外泄 */
    static Map<String, Object> view(AOperation operation) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("type", isBuy(operation) ? "购票" : "退票");
        view.put("target", target(operation));
        view.put("userChoice", userChoice(operation, LocalDateTime.now()));
        if (operation.getBizNo() != null) {
            view.put("orderNo", ToolConstants.maskOrderNo(operation.getBizNo()));
        }
        view.put("createdAt", operation.getCreatedAt() == null ? null : TIME.format(operation.getCreatedAt()));
        return view;
    }

    /** 确认对象：购票写车次、日期、区间、发车到达时刻、人数；退票写脱敏订单号与张数 */
    static String target(AOperation operation) {
        Map<String, Object> snapshot = JacksonUtil.fromJson(operation.getSummarySnapshot(), SNAPSHOT_TYPE);
        if (snapshot == null) {
            return "（信息缺失）";
        }
        if (isBuy(operation)) {
            return snapshot.get("trainCode") + " " + snapshot.get("rideDate") + " "
                    + snapshot.get("fromName") + withTime(snapshot.get("departureTime"))
                    + " → " + snapshot.get("toName") + withTime(snapshot.get("arrivalTime"))
                    + "，" + snapshot.get("passengerCount") + " 人";
        }
        Object itemIds = snapshot.get("itemIds");
        int count = itemIds instanceof List<?> list ? list.size() : 0;
        return "订单 " + ToolConstants.maskOrderNo((String) snapshot.get("orderNo")) + "，退 " + count + " 张";
    }

    /** 时刻跟在站名后面；旧记录的快照里没有时刻就不显示 */
    private static String withTime(Object time) {
        return time == null ? "" : " " + time;
    }

    /** 用户在卡片上的实际选择：只看状态与原因码，不看对话记录 */
    static String userChoice(AOperation operation, LocalDateTime now) {
        int status = operation.getStatus() == null ? -1 : operation.getStatus();
        return switch (status) {
            case AgentConstants.OPERATION_STATUS_PENDING -> operation.getExpiresAt() != null
                    && operation.getExpiresAt().isBefore(now)
                    ? "用户没有选择，确认单已失效" : "等待用户在卡片上选择";
            case AgentConstants.OPERATION_STATUS_EXECUTING -> "用户已确认，正在处理";
            case AgentConstants.OPERATION_STATUS_SUCCESS -> isBuy(operation)
                    ? "用户已确认，已下单（待支付）" : "用户已确认，退款申请已受理";
            case AgentConstants.OPERATION_STATUS_FAILED -> "用户已确认，但没有成功";
            case AgentConstants.OPERATION_STATUS_UNKNOWN -> "用户已确认，结果还在确认中";
            case AgentConstants.OPERATION_STATUS_CANCELLED -> cancelReason(operation.getErrorCode());
            case AgentConstants.OPERATION_STATUS_EXPIRED -> "用户没有选择，确认单已失效";
            default -> "状态未知";
        };
    }

    /** 已取消的原因：用户自己取消、被新确认单取代，或用户确认了但复检没通过 */
    private static String cancelReason(String errorCode) {
        if (errorCode == null) {
            return "已取消";
        }
        return switch (errorCode) {
            case "USER_CANCELLED" -> "用户已取消";
            case "OVERWRITTEN" -> "被之后的新确认单取代，用户没有选择";
            case ToolResult.CODE_STOCK_CHANGED -> "用户已确认，但车票价格或余票已变化，没有下单";
            case ToolResult.CODE_REF_INVALID -> "用户已确认，但乘车人信息已变化，没有下单";
            default -> "已取消";
        };
    }

    private static boolean isBuy(AOperation operation) {
        return operation.getType() != null && operation.getType() == AgentConstants.OPERATION_TYPE_BUY;
    }
}
