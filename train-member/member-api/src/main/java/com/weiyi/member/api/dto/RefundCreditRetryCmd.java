package com.weiyi.member.api.dto;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 退款入账重试命令（business 退款重试驱动 → member 钱包入账）：
 * 金额与归属以 business 批次行为准，member 侧按 batchNo 幂等入账。
 */
@Data
public class RefundCreditRetryCmd implements Serializable {

    /** 退款批次号（幂等键，同钱包流水 biz_no） */
    private String batchNo;

    /** 入账对象 = 原购票人（下单人） */
    private Long memberId;

    /** 入账金额 */
    private BigDecimal amount;
}
