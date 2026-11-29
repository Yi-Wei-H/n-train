package com.weiyi.agent.api.api;

import com.weiyi.agent.api.dto.AUserMemoryOverviewDTO;
import com.weiyi.agent.api.dto.AUserMemorySettingDTO;
import com.weiyi.agent.api.dto.AUserMemoryViewDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * 用户记忆接口（管理端，只读查看 + 分别清空 + 列表概览 + 开关切换）。管理权限唯一收口在 admin 侧 Shiro RBAC，
 * RPC 内网路径不做身份校验；清空哪份只动哪份，另一份不受影响。
 */
@FeignClient(name = "train-agent", contextId = "agentUserMemoryApi")
public interface AgentUserMemoryApi {

    /** 深记忆 + 记忆笔记 + 开关状态；没有记录的文档按空内容展示 */
    @GetMapping("/ag/user-memory/{userId}")
    AUserMemoryViewDTO view(@PathVariable("userId") long userId);

    /** 清空该用户深记忆（记忆笔记不受影响），递增纪元作废在途记忆任务 */
    @DeleteMapping("/ag/user-memory/{userId}/deep")
    void clearDeep(@PathVariable("userId") long userId);

    /** 清空该用户记忆笔记（深记忆不受影响），递增纪元作废在途记忆任务 */
    @DeleteMapping("/ag/user-memory/{userId}/note")
    void clearNote(@PathVariable("userId") long userId);

    /** 批量记忆概览：供管理端列表补全开关状态与两份文档的更新时间 */
    @PostMapping("/ag/user-memory/overview")
    List<AUserMemoryOverviewDTO> overview(@RequestBody List<Long> userIds);

    /** 管理端切换总开关，返回最新设置 */
    @PutMapping("/ag/user-memory/{userId}/setting")
    AUserMemorySettingDTO updateSetting(@PathVariable("userId") long userId, @RequestParam("enabled") int enabled);
}
