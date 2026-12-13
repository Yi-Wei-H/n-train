package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.ToolGroup;
import com.weiyi.agent.server.entity.ATool;
import com.weiyi.agent.server.mapper.AToolMapper;
import com.weiyi.agent.server.service.memory.MemoryCommandValidator;
import com.weiyi.agent.server.service.memory.MemoryDocumentService;
import com.weiyi.business.api.api.TicketQueryApi;
import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import com.weiyi.member.api.api.OrderBizApi;
import com.weiyi.member.api.api.PassengerApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.support.StaticApplicationContext;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ToolRegistryReconcilerTest {

    private StaticApplicationContext ctx;
    private AToolMapper toolMapper;
    private RedisService redisService;
    private ToolRegistryReconciler reconciler;

    @BeforeEach
    void setUp() {
        ctx = new StaticApplicationContext();
        ctx.registerBean(TicketQueryTools.class, () -> new TicketQueryTools(
                mock(TicketQueryApi.class), mock(ToolRefManager.class), mock(WorkMemoryStore.class)));
        ctx.registerBean(PassengerTools.class, () -> new PassengerTools(
                mock(PassengerApi.class), mock(ToolRefManager.class)));
        ctx.registerBean(OrderQueryTools.class, () -> new OrderQueryTools(
                mock(OrderBizApi.class), mock(ToolRefManager.class)));
        ctx.registerBean(OperationQueryTools.class, () -> new OperationQueryTools(mock(OperationService.class)));
        ctx.registerBean(PrepareTools.class, () -> new PrepareTools(
                mock(TicketQueryApi.class), mock(PassengerApi.class), mock(OrderBizApi.class),
                mock(ToolRefManager.class), mock(WorkMemoryStore.class), mock(OperationService.class),
                new AgentProperties()));
        ctx.registerBean(MemoryNoteTools.class, () -> new MemoryNoteTools(
                mock(MemoryDocumentService.class), mock(MemoryCommandValidator.class), new AgentProperties()));
        ctx.registerBean(DeepMemoryTools.class, () -> new DeepMemoryTools(
                mock(MemoryDocumentService.class), mock(MemoryCommandValidator.class), new AgentProperties()));
        ctx.refresh();

        toolMapper = mock(AToolMapper.class);
        redisService = mock(RedisService.class);
        reconciler = new ToolRegistryReconciler(ctx, toolMapper, redisService);
    }

    @Test
    @DisplayName("扫描全部 12 个 @ToolMeta 方法，记忆工具名取 @Tool.name 而非 Java 方法名")
    void scanAllTwelveTools() {
        Map<String, ToolRegistryReconciler.ScannedTool> scanned = reconciler.scanCodeTools();
        assertEquals(12, scanned.size());
        assertTrue(scanned.containsKey("queryTickets"));
        assertTrue(scanned.containsKey("prepareBuy"));
        assertTrue(scanned.containsKey("readMemoryNote"));
        assertTrue(scanned.containsKey("writeDeepMemory"));
        assertEquals(ToolGroup.MEMORY.code(), scanned.get("readMemoryNote").toolGroup());
        assertEquals(2, scanned.get("prepareBuy").riskLevel());
    }

    @Test
    @DisplayName("对账：同步事实列不碰 description 与 status，缺失置 missing=1，恢复置 missing=0")
    void reconcileSyncsFactsAndMissingFlag() {
        ATool staleExisting = new ATool();
        staleExisting.setId(1L);
        staleExisting.setToolName("queryStations");
        staleExisting.setToolGroup("old_group");
        staleExisting.setDisplayName("旧名称");
        staleExisting.setDescription("管理员手写说明");
        staleExisting.setRiskLevel(2);
        staleExisting.setSortNo(99);
        staleExisting.setMissing(1);
        staleExisting.setStatus(AgentConstants.STATUS_OFF);

        ATool deletedInCode = new ATool();
        deletedInCode.setId(99L);
        deletedInCode.setToolName("legacyRemovedTool");
        deletedInCode.setToolGroup("ticket_query");
        deletedInCode.setDisplayName("已下线工具");
        deletedInCode.setRiskLevel(1);
        deletedInCode.setMissing(0);
        deletedInCode.setStatus(AgentConstants.STATUS_ON);

        when(toolMapper.selectList(null)).thenReturn(List.of(staleExisting, deletedInCode));

        reconciler.reconcile();

        ArgumentCaptor<ATool> updatedCaptor = ArgumentCaptor.forClass(ATool.class);
        verify(toolMapper, org.mockito.Mockito.atLeast(2)).updateById(updatedCaptor.capture());

        ATool synced = updatedCaptor.getAllValues().stream()
                .filter(t -> "queryStations".equals(t.getToolName()))
                .findFirst().orElseThrow();
        assertEquals("ticket_query", synced.getToolGroup());
        assertEquals("车站查询", synced.getDisplayName());
        assertEquals(1, synced.getRiskLevel());
        assertEquals(0, synced.getMissing());
        assertEquals("管理员手写说明", synced.getDescription());
        assertEquals(AgentConstants.STATUS_OFF, synced.getStatus());

        ATool missingTool = updatedCaptor.getAllValues().stream()
                .filter(t -> "legacyRemovedTool".equals(t.getToolName()))
                .findFirst().orElseThrow();
        assertEquals(1, missingTool.getMissing());

        verify(redisService).increment(RedisKeys.ORCH_VERSION);
    }
}
