package com.weiyi.agent.server.controller.rpc;

import com.weiyi.agent.api.api.AgentMemorySweepApi;
import com.weiyi.agent.server.service.memory.MemoryDreamScanService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MemorySweepController implements AgentMemorySweepApi {

    private final MemoryDreamScanService dreamScanService;

    @Override
    public int sweepDream() {
        return dreamScanService.scan();
    }
}
