package com.weiyi.member.controller.rpc;

import com.weiyi.common.core.util.BeanCopyUtils;
import com.weiyi.member.api.api.PassengerApi;
import com.weiyi.member.api.dto.MemberPassengerDTO;
import com.weiyi.member.dto.PassengerDTO;
import com.weiyi.member.service.PassengerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 乘车人服务间 RPC 端点：路径完全由 {@link PassengerApi} 契约决定，
 * 本类禁止加类级 @RequestMapping —— 否则会与契约路径拼接成 /passenger/rpc/passenger/list，调用方 404。
 */
@RestController
@RequiredArgsConstructor
public class PassengerRpcController implements PassengerApi {

    private final PassengerService passengerService;

    @Override
    public List<MemberPassengerDTO> listByMember(long memberId) {
        List<PassengerDTO> passengerDTOS = passengerService.listByMember(memberId);
        return BeanCopyUtils.copyList(passengerDTOS, MemberPassengerDTO.class);
    }
}
