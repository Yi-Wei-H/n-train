package com.weiyi.agent.api.api;

import com.weiyi.agent.api.dto.ANodeReq;
import com.weiyi.agent.api.dto.ANodeTreeDTO;
import com.weiyi.agent.api.dto.APromptCheckDTO;
import com.weiyi.agent.api.dto.APromptCheckReq;
import com.weiyi.agent.api.dto.APromptDTO;
import com.weiyi.agent.api.dto.APromptReq;
import com.weiyi.agent.api.dto.APromptVersionDTO;
import com.weiyi.agent.api.dto.AToolDTO;
import com.weiyi.agent.api.dto.AToolUpdateReq;
import jakarta.validation.Valid;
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
 * AI 编排接口（管理端）：节点树、工具注册表、提示词三块配置的读写与校验。
 */
@FeignClient(name = "train-agent", contextId = "agentOrchestrationApi")
public interface AgentOrchestrationApi {

    /** 节点树：根为路由节点，children 嵌套；含挂载工具名与提示词版本 */
    @GetMapping("/ag/orch/tree")
    List<ANodeTreeDTO> tree();

    /** 保存节点（新增与编辑同一接口，含工具勾选与提示词） */
    @PostMapping("/ag/orch/node/create-or-update")
    void saveNode(@RequestBody @Valid ANodeReq req);

    /** 删除节点（有子节点的节点拒绝；连同提示词、历史版本、挂载一并删除） */
    @DeleteMapping("/ag/orch/node/{id}")
    void deleteNode(@PathVariable("id") long id);

    /** 工具注册表全量 */
    @GetMapping("/ag/orch/tools")
    List<AToolDTO> tools();

    /** 改工具说明或启停 */
    @PutMapping("/ag/orch/tool")
    void updateTool(@RequestBody @Valid AToolUpdateReq req);

    /** 提示词全量：节点提示词与记忆/其他提示词 */
    @GetMapping("/ag/orch/prompts")
    List<APromptDTO> prompts();

    /** 按 id 改提示词正文（保存即产生新版本）；名称、类型、所属节点不可改 */
    @PostMapping("/ag/orch/prompt")
    void savePrompt(@RequestBody @Valid APromptReq req);

    /** 提示词校验与样例预览渲染 */
    @PostMapping("/ag/orch/prompt/check")
    APromptCheckDTO checkPrompt(@RequestBody @Valid APromptCheckReq req);

    /** 提示词历史版本（版本号倒序） */
    @GetMapping("/ag/orch/prompt/{id}/versions")
    List<APromptVersionDTO> promptVersions(@PathVariable("id") long id);

    /** 回滚到指定版本：用旧正文生成一个新版本，历史只增不改 */
    @PostMapping("/ag/orch/prompt/{id}/rollback/{version}")
    void rollbackPrompt(@PathVariable("id") long id, @PathVariable("version") int version,
                        @RequestParam("operatorId") Long operatorId);
}
