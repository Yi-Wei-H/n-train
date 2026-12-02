package com.weiyi.member.controller.rpc;

import com.weiyi.member.api.api.MemberSweepApi;
import com.weiyi.member.api.dto.RefundCreditRetryCmd;
import com.weiyi.member.service.OrderBizService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

/** 巡检端点（train-task 定时 / business 退款重试驱动经 Feign 触发，网关不对外暴露） */
@RestController
@RequiredArgsConstructor
public class MemberSweepController implements MemberSweepApi {

    private final OrderBizService orderBizService;

    @Override
    public int sweepRefundConfirms() {
        return orderBizService.sweepRefundConfirms();
    }

    @Override
    public BigDecimal retryRefundCredit(RefundCreditRetryCmd cmd) {
        return orderBizService.retryRefundCredit(cmd);
    }
}
