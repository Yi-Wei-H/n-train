package com.weiyi.agent.api.api;

import com.weiyi.agent.api.dto.ANodeReq;
import com.weiyi.agent.api.dto.ANodeTreeDTO;
import com.weiyi.agent.api.dto.APromptDTO;
import com.weiyi.agent.api.dto.APromptReq;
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

import java.util.List;

/**
 * AI 编排接口（管理端）：节点树、工具注册表、提示词三块配置的读写。
 * 只做配置的增删改查与保存校验，引擎按配置执行由后续步骤接入。
 */
@FeignClient(name = "train-agent", contextId = "agentOrchestrationApi")
public interface AgentOrchestrationApi {

    /** 节点树：根为路由节点，children 嵌套；含挂载工具名、推导的确认协议与提示词生效来源 */
    @GetMapping("/ag/orch/tree")
    List<ANodeTreeDTO> tree();

    /** 保存节点（新增与编辑同一接口，含工具勾选与提示词） */
    @PostMapping("/ag/orch/node/create-or-update")
    void saveNode(@RequestBody @Valid ANodeReq req);

    /** 删除节点（逻辑删除，受保护节点与有子节点的节点拒绝） */
    @DeleteMapping("/ag/orch/node/{id}")
    void deleteNode(@PathVariable("id") long id);

    /** 工具注册表全量 */
    @GetMapping("/ag/orch/tools")
    List<AToolDTO> tools();

    /** 改工具说明或启停 */
    @PutMapping("/ag/orch/tool")
    void updateTool(@RequestBody @Valid AToolUpdateReq req);

    /** 提示词全量（含未挂节点的场景） */
    @GetMapping("/ag/orch/prompts")
    List<APromptDTO> prompts();

    /** 单独保存提示词 */
    @PostMapping("/ag/orch/prompt")
    void savePrompt(@RequestBody @Valid APromptReq req);
}
