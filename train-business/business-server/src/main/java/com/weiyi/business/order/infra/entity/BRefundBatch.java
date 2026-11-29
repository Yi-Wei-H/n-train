package com.weiyi.business.order.infra.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款批次（退票异步受理）：申请（0 处理中）→ 执行（MQ 消费/扫描驱动：会员域入账 + 确认）→ 1 已确认；
 */
@Data
@TableName("b_refund_batch")
public class BRefundBatch implements Serializable {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String batchNo;

    private Long orderId;

    private Long memberId;

    private BigDecimal refundAmount;

    /** 0 处理中（已申请，等入账+确认） 1 已确认（明细已退、座位已释放） 2 失败（重试穷尽终态） */
    private Integer status;

    /** 已重试次数（MQ 重投与扫描共享计数，上限 OrderProperties.refundMaxRetry） */
    private Integer retryCount;

    private LocalDateTime createdAt;

    private LocalDateTime confirmedAt;
}
