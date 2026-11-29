package com.weiyi.common.core.constant;

/**
 * 订单域状态常量（与 DDL 注释一致，DB 存 TINYINT）。
 */
public final class StatusConsts {

    private StatusConsts() {
    }

    /** b_order.order_status */
    public static final int ORDER_WAIT_PAY = 0;
    public static final int ORDER_PAID = 1;          // 已支付(待出行)
    public static final int ORDER_TRAVELED = 2;      // 已出行
    public static final int ORDER_COMPLETED = 3;     // 已完成
    public static final int ORDER_CANCELED = 4;      // 已取消(超时/手动)
    public static final int ORDER_REFUNDING = 5;     // 退款中
    public static final int ORDER_CLOSED = 6;        // 已关闭

    /** b_order.cancel_type */
    public static final int CANCEL_TIMEOUT = 1;
    public static final int CANCEL_MANUAL = 2;

    /** b_order_item.item_status */
    public static final int ITEM_WAIT_PAY = 0;
    public static final int ITEM_PAID = 1;
    public static final int ITEM_TRAVELED = 2;
    public static final int ITEM_REFUNDING = 3;
    public static final int ITEM_REFUNDED = 4;
    public static final int ITEM_REFUND_FAILED = 5; // 退款失败（重试穷尽终态，可重新发起退票）

    /** m_ticket.ticket_status */
    public static final int TICKET_WAIT_RIDE = 1;
    public static final int TICKET_TRAVELED = 2;
    public static final int TICKET_REFUNDED = 3;
    public static final int TICKET_INVALID = 4;

    /** b_refund_batch.status（退票异步受理，见 doc/design/退票异步受理设计.md） */
    public static final int REFUND_BATCH_PROCESSING = 0;  // 处理中（已申请，等入账+确认）
    public static final int REFUND_BATCH_CONFIRMED = 1;   // 已确认（明细已退、座位已释放）
    public static final int REFUND_BATCH_FAILED = 2;      // 失败（重试穷尽终态，明细转退款失败可重新发起）

    /** m_wallet_flow.flow_type */
    public static final int FLOW_RECHARGE = 1;
    public static final int FLOW_PAY = 2;
    public static final int FLOW_REFUND = 3;

    /** 席别 */
    public static final int SEAT_BUSINESS = 1;
    public static final int SEAT_FIRST = 2;
    public static final int SEAT_SECOND = 3;
    public static final int SEAT_HARD_SLEEPER = 4;
    public static final int SEAT_HARD = 5;

    /** 车次类型 */
    public static final int TRAIN_GAOTIE = 1;
    public static final int TRAIN_DONGCHE = 2;
    public static final int TRAIN_PUAI = 3;
    public static final int TRAIN_ZHIDA = 4;

    /** b_payment.pay_status */
    public static final int PAY_PROCESSING = 0;
    public static final int PAY_SUCCESS = 1;
    public static final int PAY_FAIL = 2;

    /** b_daily_train.status（发车状态巡检推进） */
    public static final int TRAIN_STATUS_NOT_DEPARTED = 0;  // 未发车
    public static final int TRAIN_STATUS_RUNNING = 1;       // 运行中
    public static final int TRAIN_STATUS_ARRIVED = 2;       // 已到达
}
