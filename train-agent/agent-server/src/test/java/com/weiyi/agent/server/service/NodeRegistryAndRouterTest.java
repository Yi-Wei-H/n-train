package com.weiyi.agent.server.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.weiyi.agent.server.ai.prompt.PromptAssembler;
import com.weiyi.agent.server.ai.prompt.PromptValidator;
import com.weiyi.agent.server.ai.prompt.StructuredOutputInvoker;
import com.weiyi.agent.server.ai.provider.LlmProviderRegistry;
import com.weiyi.agent.server.ai.tool.WorkMemoryStore;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.dto.IntentDecision;
import com.weiyi.agent.server.entity.ANode;
import com.weiyi.agent.server.entity.ANodeTool;
import com.weiyi.agent.server.entity.APrompt;
import com.weiyi.agent.server.entity.ATool;
import com.weiyi.agent.server.mapper.ANodeMapper;
import com.weiyi.agent.server.mapper.ANodeToolMapper;
import com.weiyi.agent.server.mapper.APromptMapper;
import com.weiyi.agent.server.mapper.AToolMapper;
import com.weiyi.agent.server.service.chat.IntentRouterService;
import com.weiyi.agent.server.service.conversation.AMessageService;
import com.weiyi.agent.server.service.model.AModelService;
import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NodeRegistryAndRouterTest {

    private ANodeMapper nodeMapper;
    private ANodeToolMapper nodeToolMapper;
    private AToolMapper toolMapper;
    private APromptMapper promptMapper;
    private RedisService redisService;
    private NodeRegistry nodeRegistry;
    private AtomicLong remoteVersion;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ANode.class);
        TableInfoHelper.initTableInfo(assistant, ANodeTool.class);
        TableInfoHelper.initTableInfo(assistant, ATool.class);
        TableInfoHelper.initTableInfo(assistant, APrompt.class);
    }

    @BeforeEach
    void setUp() {
        nodeMapper = mock(ANodeMapper.class);
        nodeToolMapper = mock(ANodeToolMapper.class);
        toolMapper = mock(AToolMapper.class);
        promptMapper = mock(APromptMapper.class);
        redisService = mock(RedisService.class);
        remoteVersion = new AtomicLong(1L);
        when(redisService.getCounter(RedisKeys.ORCH_VERSION)).thenAnswer(inv -> remoteVersion.get());

        nodeRegistry = new NodeRegistry(
                nodeMapper, nodeToolMapper, toolMapper, promptMapper,
                new PromptValidator(new AgentProperties()), redisService);
    }

    @Test
    @DisplayName("过滤停用/缺失/不可挂工具，且 Redis 版本号变化触发重载")
    void toolFilteringAndVersionReload() {
        ANode root = node(1L, 0L, "root", 1, null, AgentConstants.STATUS_ON);
        ANode chat = node(2L, 1L, "chat", 2, AgentConstants.FSM_CHAT, AgentConstants.STATUS_ON);
        ANode buy = node(4L, 1L, "ticket_buy", 2, AgentConstants.FSM_BUY, AgentConstants.STATUS_ON);
        ANode rag = node(7L, 1L, "rag_question", 2, null, AgentConstants.STATUS_OFF);

        ATool stations = tool("queryStations", "ticket_query", 1, 0);
        ATool disabled = tool("queryTickets", "ticket_query", 2, 0);
        ATool missing = tool("queryTicketDetail", "ticket_query", 1, 1);
        ATool memory = tool("writeMemoryNote", "memory", 1, 0);

        ANodeTool m1 = mount(4L, "queryStations");
        ANodeTool m2 = mount(4L, "queryTickets");
        ANodeTool m3 = mount(4L, "queryTicketDetail");
        ANodeTool m4 = mount(4L, "writeMemoryNote");

        when(nodeMapper.selectList(any())).thenReturn(List.of(root, chat, buy, rag));
        when(toolMapper.selectList(null)).thenReturn(List.of(stations, disabled, missing, memory));
        when(nodeToolMapper.selectList(null)).thenReturn(List.of(m1, m2, m3, m4));
        when(promptMapper.selectList(null)).thenReturn(List.of(
                nodePrompt(1L, "路由", "sys", "usr {historyMessages} {userContent}"),
                nodePrompt(2L, "普通交流", "sys", "usr {historyMessages} {userContent}"),
                nodePrompt(4L, "购票", "sys", "usr {historyMessages} {userContent}")));

        Set<String> enabled = nodeRegistry.enabledToolsOfNode(4L);
        assertEquals(Set.of("queryStations"), enabled);

        // 模拟管理端重新启用 queryTickets 并递增版本号
        disabled.setStatus(AgentConstants.STATUS_ON);
        remoteVersion.incrementAndGet();

        Set<String> reloaded = nodeRegistry.enabledToolsOfNode(4L);
        assertEquals(Set.of("queryStations", "queryTickets"), reloaded);
    }

    @Test
    @DisplayName("路由归一化按启用子节点集合判定：停用节点降级 chat，低置信走 clarify")
    void routerNormalizationUsesEnabledChildren() {
        ANode root = node(1L, 0L, "root", 1, null, AgentConstants.STATUS_ON);
        ANode chat = node(2L, 1L, "chat", 2, AgentConstants.FSM_CHAT, AgentConstants.STATUS_ON);
        ANode buy = node(4L, 1L, "ticket_buy", 2, AgentConstants.FSM_BUY, AgentConstants.STATUS_ON);
        ANode clarify = node(6L, 1L, "clarify", 2, null, AgentConstants.STATUS_ON);
        ANode ragDisabled = node(7L, 1L, "rag_question", 2, null, AgentConstants.STATUS_OFF);

        when(nodeMapper.selectList(any())).thenReturn(List.of(root, chat, buy, clarify, ragDisabled));
        when(toolMapper.selectList(null)).thenReturn(List.of());
        when(nodeToolMapper.selectList(null)).thenReturn(List.of());
        when(promptMapper.selectList(null)).thenReturn(List.of());

        IntentRouterService router = new IntentRouterService(
                mock(AModelService.class),
                mock(LlmProviderRegistry.class),
                nodeRegistry,
                mock(PromptAssembler.class),
                mock(StructuredOutputInvoker.class),
                mock(AMessageService.class),
                mock(WorkMemoryStore.class),
                mock(AUsageLogService.class),
                new AgentProperties());

        assertEquals("ticket_buy", normalizeViaReflection(router, new IntentDecision("ticket_buy", 0.9, "OK")));
        assertEquals("chat", normalizeViaReflection(router, new IntentDecision("rag_question", 0.9, "RAG")));
        assertEquals("clarify", normalizeViaReflection(router, new IntentDecision("ticket_buy", 0.3, "LOW")));
        assertEquals(AgentConstants.FSM_BUY, router.intentToFsm("ticket_buy"));
        assertEquals(AgentConstants.FSM_CHAT, router.intentToFsm("rag_question"));
    }

    @Test
    @DisplayName("启动期校验发现配置缺失或损坏只打日志告警，不阻断服务启动")
    void startupValidationDoesNotThrowOnBrokenConfig() {
        ANode chat = node(2L, 1L, "chat", 2, AgentConstants.FSM_CHAT, AgentConstants.STATUS_ON);
        when(nodeMapper.selectList(any())).thenReturn(List.of(chat));
        when(toolMapper.selectList(null)).thenReturn(List.of());
        when(nodeToolMapper.selectList(null)).thenReturn(List.of());
        when(promptMapper.selectList(null)).thenReturn(List.of());

        assertDoesNotThrow(() -> nodeRegistry.run(new DefaultApplicationArguments()));
        assertFalse(nodeRegistry.enabledRootChildren().stream().anyMatch(n -> "chat".equals(n.getNodeKey())));
    }

    private String normalizeViaReflection(IntentRouterService router, IntentDecision decision) {
        try {
            var method = IntentRouterService.class.getDeclaredMethod("normalizeIntent", IntentDecision.class);
            method.setAccessible(true);
            return (String) method.invoke(router, decision);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ANode node(Long id, Long parentId, String key, int type, String fsm, int status) {
        ANode n = new ANode();
        n.setId(id);
        n.setParentId(parentId);
        n.setAncestors(parentId == 0L ? "0" : "0," + parentId);
        n.setNodeKey(key);
        n.setNodeName(key);
        n.setNodeType(type);
        n.setFsmState(fsm);
        n.setSortNo(id.intValue());
        n.setStatus(status);
        return n;
    }

    private ATool tool(String name, String group, int status, int missing) {
        ATool t = new ATool();
        t.setToolName(name);
        t.setToolGroup(group);
        t.setDisplayName(name);
        t.setRiskLevel(1);
        t.setStatus(status);
        t.setMissing(missing);
        return t;
    }

    private ANodeTool mount(Long nodeId, String toolName) {
        ANodeTool m = new ANodeTool();
        m.setNodeId(nodeId);
        m.setToolName(toolName);
        return m;
    }

    private APrompt nodePrompt(Long nodeId, String name, String sys, String usr) {
        APrompt p = new APrompt();
        p.setId(nodeId + 100);
        p.setNodeId(nodeId);
        p.setName(name);
        p.setPromptType(2);
        p.setSystemPrompt(sys);
        p.setUserPrompt(usr);
        return p;
    }
}
