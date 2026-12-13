package com.weiyi.agent.server.controller.rpc;

import com.weiyi.agent.api.api.AgentOrchestrationApi;
import com.weiyi.agent.api.dto.ANodeReq;
import com.weiyi.agent.api.dto.ANodeTreeDTO;
import com.weiyi.agent.api.dto.APromptCheckDTO;
import com.weiyi.agent.api.dto.APromptCheckReq;
import com.weiyi.agent.api.dto.APromptDTO;
import com.weiyi.agent.api.dto.APromptReq;
import com.weiyi.agent.api.dto.APromptVersionDTO;
import com.weiyi.agent.api.dto.AToolDTO;
import com.weiyi.agent.api.dto.AToolUpdateReq;
import com.weiyi.agent.server.service.AOrchestrationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class OrchestrationController implements AgentOrchestrationApi {

    private final AOrchestrationService orchestrationService;

    @Override
    public List<ANodeTreeDTO> tree() {
        return orchestrationService.tree();
    }

    @Override
    public void saveNode(@Valid ANodeReq req) {
        orchestrationService.saveNode(req);
    }

    @Override
    public void deleteNode(long id) {
        orchestrationService.deleteNode(id);
    }

    @Override
    public List<AToolDTO> tools() {
        return orchestrationService.tools();
    }

    @Override
    public void updateTool(@Valid AToolUpdateReq req) {
        orchestrationService.updateTool(req);
    }

    @Override
    public List<APromptDTO> prompts() {
        return orchestrationService.prompts();
    }

    @Override
    public void savePrompt(@Valid APromptReq req) {
        orchestrationService.savePrompt(req);
    }

    @Override
    public APromptCheckDTO checkPrompt(@Valid APromptCheckReq req) {
        return orchestrationService.checkPrompt(req);
    }

    @Override
    public List<APromptVersionDTO> promptVersions(long id) {
        return orchestrationService.promptVersions(id);
    }

    @Override
    public void rollbackPrompt(long id, int version, Long operatorId) {
        orchestrationService.rollbackPrompt(id, version, operatorId);
    }
}
