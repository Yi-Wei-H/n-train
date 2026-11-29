package com.weiyi.member.api.api;

import com.weiyi.member.api.dto.RefundCreditRetryCmd;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.math.BigDecimal;

/**
 * 会员域巡检接口（train-task 定时触发 / business 退款重试驱动）：钱包侧对账兜底。
 */
@FeignClient(name = "train-member", contextId = "memberSweepApi")
public interface MemberSweepApi {

    /** 退款对账兜底：钱包已入账但订单域未确认的批次重试 confirm，返回补确认数 */
    @PostMapping("/mb/sweep/refund-confirm")
    int sweepRefundConfirms();

    /**
     * 退款入账重试（退票异步受理）：按 batchNo 幂等入账，已入账原样返回余额；
     * 入账失败抛业务异常，由调用方（business 重试驱动）决定重投或置失败。
     */
    @PostMapping("/mb/sweep/refund-retry-credit")
    BigDecimal retryRefundCredit(@RequestBody RefundCreditRetryCmd cmd);
}
