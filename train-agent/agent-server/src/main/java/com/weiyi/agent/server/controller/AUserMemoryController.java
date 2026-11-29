package com.weiyi.agent.server.controller;

import com.weiyi.agent.server.dto.AMemoryViewDTO;
import com.weiyi.agent.server.entity.AUserMemorySetting;
import com.weiyi.agent.server.req.AUserMemorySettingReq;
import com.weiyi.agent.server.service.memory.MemoryDocumentService;
import com.weiyi.agent.server.service.memory.MemoryService;
import com.weiyi.common.core.result.Result;
import com.weiyi.common.redis.ratelimit.LimitDimension;
import com.weiyi.common.redis.ratelimit.RateLimit;
import com.weiyi.common.security.context.LoginContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 记忆管理（用户侧）：深记忆与记忆笔记只读，另有分别清空与总开关；全部按 LoginContext 身份限定账户范围。
 * 写接口合并限流（USER 30/分钟，严格模式）。
 */
@RestController
@RequestMapping("ai/memories")
@RequiredArgsConstructor
public class AUserMemoryController {

    private final MemoryService memoryService;
    private final MemoryDocumentService documentService;

    /** 查看深记忆、记忆笔记与总开关（记忆关闭时内容照样返回，只是不再注入对话） */
    @GetMapping
    public Result<AMemoryViewDTO> view() {
        return Result.ok(documentService.view(LoginContext.requireMemberId()));
    }

    /** 清空深记忆（前端需二次确认后调用）：记忆笔记不受影响，在途记忆任务作废 */
    @DeleteMapping("deep")
    @RateLimit(dimension = LimitDimension.USER, count = 30, interval = 60, strict = true,
            message = "操作过于频繁，请稍后再试")
    public Result<Void> clearDeep() {
        documentService.clearDeep(LoginContext.requireMemberId());
        return Result.ok();
    }

    /** 清空记忆笔记（前端需二次确认后调用）：深记忆不受影响，在途记忆任务作废 */
    @DeleteMapping("note")
    @RateLimit(dimension = LimitDimension.USER, count = 30, interval = 60, strict = true,
            message = "操作过于频繁，请稍后再试")
    public Result<Void> clearNote() {
        documentService.clearNote(LoginContext.requireMemberId());
        return Result.ok();
    }

    /** 总开关设置（关闭递增纪元作废在途任务；重新开启后已有内容继续注入），返回最新设置 */
    @PutMapping("setting")
    @RateLimit(dimension = LimitDimension.USER, count = 30, interval = 60, strict = true,
            message = "操作过于频繁，请稍后再试")
    public Result<AUserMemorySetting> updateSetting(@RequestBody AUserMemorySettingReq req) {
        return Result.ok(memoryService.updateSetting(LoginContext.requireMemberId(),
                req.getEnabled(), req.getVersion()));
    }
}
