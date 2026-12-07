package com.weiyi.admin.controller;

import com.weiyi.agent.api.api.AgentOrchestrationApi;
import com.weiyi.agent.api.dto.ANodeReq;
import com.weiyi.agent.api.dto.ANodeTreeDTO;
import com.weiyi.agent.api.dto.APromptDTO;
import com.weiyi.agent.api.dto.APromptReq;
import com.weiyi.agent.api.dto.AToolDTO;
import com.weiyi.agent.api.dto.AToolUpdateReq;
import com.weiyi.admin.operlog.OperLog;
import com.weiyi.common.core.result.Result;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 编排管理端入口：Feign 转发 agent 契约并统一 Shiro 权限收口。
 * 节点树与工具库共用 a:node:list，提示词单独 a:prompt:save。
 */
@RestController
@RequestMapping("/orch")
@RequiredArgsConstructor
public class AdminOrchestrationController {

    private final AgentOrchestrationApi agentOrchestrationApi;

    // ---------- 节点树 ----------

    @GetMapping("/tree")
    @RequiresPermissions("a:node:list")
    public Result<List<ANodeTreeDTO>> tree() {
        return Result.ok(agentOrchestrationApi.tree());
    }

    /** 保存节点：节点、工具勾选、提示词同一请求提交 */
    @PostMapping("/node")
    @RequiresPermissions("a:node:save")
    @OperLog(module = "AI 编排", operation = "保存节点")
    public Result<Void> saveNode(@RequestBody @Valid ANodeReq req) {
        agentOrchestrationApi.saveNode(req);
        return Result.ok();
    }

    @DeleteMapping("/node/{id}")
    @RequiresPermissions("a:node:delete")
    @OperLog(module = "AI 编排", operation = "删除节点")
    public Result<Void> deleteNode(@PathVariable long id) {
        agentOrchestrationApi.deleteNode(id);
        return Result.ok();
    }

    // ---------- 工具库 ----------

    @GetMapping("/tools")
    @RequiresPermissions("a:node:list")
    public Result<List<AToolDTO>> tools() {
        return Result.ok(agentOrchestrationApi.tools());
    }

    /** 改工具说明或启停 */
    @PutMapping("/tool")
    @RequiresPermissions("a:tool:save")
    @OperLog(module = "AI 编排", operation = "修改工具")
    public Result<Void> updateTool(@RequestBody @Valid AToolUpdateReq req) {
        agentOrchestrationApi.updateTool(req);
        return Result.ok();
    }

    // ---------- 提示词 ----------

    @GetMapping("/prompts")
    @RequiresPermissions("a:node:list")
    public Result<List<APromptDTO>> prompts() {
        return Result.ok(agentOrchestrationApi.prompts());
    }

    /** 单独保存提示词（未挂节点的场景） */
    @PostMapping("/prompt")
    @RequiresPermissions("a:prompt:save")
    @OperLog(module = "AI 编排", operation = "保存提示词")
    public Result<Void> savePrompt(@RequestBody @Valid APromptReq req) {
        agentOrchestrationApi.savePrompt(req);
        return Result.ok();
    }
}
