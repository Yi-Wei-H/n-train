package com.weiyi.agent.server.controller.rpc;

import com.weiyi.agent.api.api.AgentUserMemoryApi;
import com.weiyi.agent.api.dto.AUserMemoryOverviewDTO;
import com.weiyi.agent.api.dto.AUserMemorySettingDTO;
import com.weiyi.agent.api.dto.AUserMemoryViewDTO;
import com.weiyi.agent.server.service.memory.MemoryDocumentService;
import com.weiyi.agent.server.service.memory.MemoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequiredArgsConstructor
public class UserMemoryController implements AgentUserMemoryApi {

    private final MemoryDocumentService documentService;
    private final MemoryService memoryService;

    @Override
    public AUserMemoryViewDTO view(long userId) {
        return documentService.adminView(userId);
    }

    @Override
    public void clearDeep(long userId) {
        documentService.clearDeep(userId);
    }

    @Override
    public void clearNote(long userId) {
        documentService.clearNote(userId);
    }

    @Override
    public List<AUserMemoryOverviewDTO> overview(List<Long> userIds) {
        return new ArrayList<>(memoryService.overviewOf(userIds).values());
    }

    @Override
    public AUserMemorySettingDTO updateSetting(long userId, int enabled) {
        return memoryService.updateSettingByAdmin(userId, enabled);
    }
}
