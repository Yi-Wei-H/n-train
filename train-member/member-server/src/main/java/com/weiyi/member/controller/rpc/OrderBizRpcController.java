package com.weiyi.member.controller.rpc;

import com.weiyi.common.core.result.PageResult;
import com.weiyi.member.api.api.OrderBizApi;
import com.weiyi.member.api.dto.MemberOperationResultDTO;
import com.weiyi.member.api.dto.MemberOrderDTO;
import com.weiyi.member.api.dto.MemberRefundResultDTO;
import com.weiyi.member.api.dto.OrderBizCreateCmd;
import com.weiyi.member.api.dto.OrderBizRefundCmd;
import com.weiyi.member.service.MemberOrderRpcService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 订单服务间 RPC 端点
 */
@RestController
@RequiredArgsConstructor
public class OrderBizRpcController implements OrderBizApi {

    private final MemberOrderRpcService orderRpcService;

    @Override
    public PageResult<MemberOrderDTO> list(long memberId, List<Integer> orderStatus, long pageNum, long pageSize) {
        return orderRpcService.list(memberId, orderStatus, pageNum, pageSize);
    }

    @Override
    public MemberOrderDTO detail(long orderId, long memberId) {
        return orderRpcService.detail(orderId, memberId);
    }

    @Override
    public MemberOrderDTO create(@Valid OrderBizCreateCmd cmd) {
        return orderRpcService.create(cmd);
    }

    @Override
    public MemberRefundResultDTO refund(@Valid OrderBizRefundCmd cmd) {
        return orderRpcService.refund(cmd);
    }

    @Override
    public MemberOperationResultDTO queryOperationResult(String idempotencyKey) {
        return orderRpcService.queryOperationResult(idempotencyKey);
    }
}
