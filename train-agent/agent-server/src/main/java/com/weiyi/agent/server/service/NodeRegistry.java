package com.weiyi.agent.server.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.agent.api.dto.APromptCheckDTO;
import com.weiyi.agent.server.ai.prompt.PromptValidator;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.PromptScene;
import com.weiyi.agent.server.constant.ToolGroup;
import com.weiyi.agent.server.entity.ANode;
import com.weiyi.agent.server.entity.ANodeTool;
import com.weiyi.agent.server.entity.APrompt;
import com.weiyi.agent.server.entity.ATool;
import com.weiyi.agent.server.mapper.ANodeMapper;
import com.weiyi.agent.server.mapper.ANodeToolMapper;
import com.weiyi.agent.server.mapper.APromptMapper;
import com.weiyi.agent.server.mapper.AToolMapper;
import com.weiyi.common.core.exception.BusinessException;
import com.weiyi.common.core.exception.ErrorCode;
import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AI 编排运行时注册表：内存持有节点树、挂载工具、编译后的提示词。
 *
 * <p>基于 Redis 版本号 {@link RedisKeys#ORCH_VERSION} 实现多实例热重载：每次取用前读取版本号，
 * 与本地快照一致直接走内存，不一致则整体重载。管理端任何保存/删除/回滚在事务提交后递增版本号。
 * 启动期对节点与提示词可用性做全量校验，发现问题打 ERROR/WARN 日志告警，不阻断服务启动。
 */
@Slf4j
@Service
@Order(20)
@RequiredArgsConstructor
public class NodeRegistry implements ApplicationRunner {

    private static final List<String> REQUIRED_NON_NODE_PROMPTS = List.of(
            PromptScene.TASK_SWITCH.key(),
            PromptScene.TITLE_NAMING.key(),
            PromptScene.MEMORY_NOTE_UPDATE.key(),
            PromptScene.MEMORY_DREAM_DISTILL.key(),
            PromptScene.MEMORY_DREAM_RESTRUCTURE.key());

    private final ANodeMapper nodeMapper;
    private final ANodeToolMapper nodeToolMapper;
    private final AToolMapper toolMapper;
    private final APromptMapper promptMapper;
    private final PromptValidator promptValidator;
    private final RedisService redisService;

    private final AtomicLong localVersion = new AtomicLong(-1L);
    private volatile Snapshot snapshot;

    @Override
    public void run(ApplicationArguments args) {
        try {
            LoadResult loaded = doReload(safeReadRemoteVersion());
            validateStartupAvailability(loaded);
        } catch (Exception e) {
            log.error("[orch] 编排配置启动加载与校验失败（不影响服务启动，请尽快排查库内配置）", e);
        }
    }

    /**
     * 管理端写操作后递增编排版本号：若当前在 Spring 事务中则等事务提交后再 INCR，
     * 避免其他实例在事务未提交时就读到旧库数据并缓存成新版本号。
     */
    public void bumpVersion() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    incrementRemoteVersion();
                }
            });
        } else {
            incrementRemoteVersion();
        }
    }

    /** 获取当前启用的根节点（parent_id = 0） */
    public ANode requireRootNode() {
        Snapshot snap = currentSnapshot();
        if (snap.rootNode() == null) {
            throw new BusinessException(ErrorCode.ORCH_CONFIG_INVALID, "顶层路由节点未启用或不存在");
        }
        return snap.rootNode();
    }

    /** 获取当前启用的根节点直接子节点列表（按 sort_no, id 升序） */
    public List<ANode> enabledRootChildren() {
        return currentSnapshot().enabledRootChildren();
    }

    /** 按标识获取启用中的节点；未启用或不存在返回 null */
    public ANode findEnabledNodeByKey(String nodeKey) {
        if (!StringUtils.hasText(nodeKey)) {
            return null;
        }
        return currentSnapshot().enabledNodeByKey().get(nodeKey.trim());
    }

    /**
     * 按当前 FSM 状态解析对话分支节点；停用或未知时回落兜底节点（chat）。
     */
    public ANode resolveBranchNode(String branchFsm) {
        Snapshot snap = currentSnapshot();
        ANode resolved = null;
        if (AgentConstants.FSM_IDLE.equals(branchFsm)) {
            resolved = snap.enabledNodeByKey().get(AgentConstants.INTENT_CLARIFY);
        } else if (StringUtils.hasText(branchFsm)) {
            resolved = snap.enabledNodeByFsm().get(branchFsm);
        }
        if (resolved == null) {
            resolved = fallbackChatNode(snap);
        }
        if (resolved == null) {
            throw new BusinessException(ErrorCode.ORCH_CONFIG_INVALID, "未找到可用的对话节点配置");
        }
        return resolved;
    }

    /** 兜底节点标识（优先 fsm_state=CHAT 的启用节点，否则 node_key=chat，最后兜底 "chat"） */
    public String fallbackIntentKey() {
        ANode chat = fallbackChatNode(currentSnapshot());
        return chat != null ? chat.getNodeKey() : AgentConstants.INTENT_CHAT;
    }

    /** 获取节点允许、已启用、未缺失且所在组在白名单内的工具名集合 */
    public Set<String> enabledToolsOfNode(Long nodeId) {
        if (nodeId == null) {
            return Set.of();
        }
        return currentSnapshot().enabledToolsByNodeId().getOrDefault(nodeId, Set.of());
    }

    /** 按节点 ID 读取编译后的提示词对 */
    public CompiledPrompt requirePromptByNodeId(Long nodeId) {
        CompiledPrompt prompt = nodeId == null ? null : currentSnapshot().promptByNodeId().get(nodeId);
        if (prompt == null) {
            throw new BusinessException(ErrorCode.ORCH_CONFIG_INVALID, "节点提示词未配置或不可用，nodeId=" + nodeId);
        }
        return prompt;
    }

    /** 按名称读取非节点提示词（记忆 / 其他） */
    public CompiledPrompt requirePromptByName(String name) {
        CompiledPrompt prompt = StringUtils.hasText(name) ? currentSnapshot().promptByName().get(name.trim()) : null;
        if (prompt == null) {
            throw new BusinessException(ErrorCode.ORCH_CONFIG_INVALID, "系统提示词未配置或不可用：" + name);
        }
        return prompt;
    }

    private Snapshot currentSnapshot() {
        long remoteVersion = safeReadRemoteVersion();
        Snapshot current = this.snapshot;
        if (current == null || remoteVersion != localVersion.get()) {
            synchronized (this) {
                remoteVersion = safeReadRemoteVersion();
                current = this.snapshot;
                if (current == null || remoteVersion != localVersion.get()) {
                    current = doReload(remoteVersion).snapshot();
                }
            }
        }
        return current;
    }

    private LoadResult doReload(long targetVersion) {
        List<ANode> nodes = nodeMapper.selectList(Wrappers.<ANode>lambdaQuery()
                .orderByAsc(ANode::getSortNo)
                .orderByAsc(ANode::getId));
        List<ANodeTool> mounts = nodeToolMapper.selectList(null);
        List<ATool> tools = toolMapper.selectList(null);
        List<APrompt> prompts = promptMapper.selectList(null);

        Map<String, ATool> toolByName = new HashMap<>();
        for (ATool tool : tools) {
            toolByName.put(tool.getToolName(), tool);
        }

        ANode rootNode = null;
        Map<Long, ANode> nodeById = new LinkedHashMap<>();
        Map<String, ANode> enabledByKey = new LinkedHashMap<>();
        Map<String, ANode> enabledByFsm = new LinkedHashMap<>();
        for (ANode node : nodes) {
            nodeById.put(node.getId(), node);
            boolean enabled = Integer.valueOf(AgentConstants.STATUS_ON).equals(node.getStatus());
            if (Long.valueOf(0L).equals(node.getParentId()) && enabled && rootNode == null) {
                rootNode = node;
            }
            if (enabled) {
                enabledByKey.put(node.getNodeKey(), node);
                if (StringUtils.hasText(node.getFsmState())) {
                    enabledByFsm.putIfAbsent(node.getFsmState().trim(), node);
                }
            }
        }

        List<ANode> rootChildren = new ArrayList<>();
        if (rootNode != null) {
            Long rootId = rootNode.getId();
            for (ANode node : nodes) {
                if (rootId.equals(node.getParentId())
                        && Integer.valueOf(AgentConstants.STATUS_ON).equals(node.getStatus())) {
                    rootChildren.add(node);
                }
            }
        }

        Map<Long, Set<String>> enabledToolsByNodeId = new HashMap<>();
        for (ANodeTool mount : mounts) {
            ATool tool = toolByName.get(mount.getToolName());
            if (isToolEffective(tool)) {
                enabledToolsByNodeId.computeIfAbsent(mount.getNodeId(), k -> new LinkedHashSet<>())
                        .add(mount.getToolName());
            }
        }
        enabledToolsByNodeId.replaceAll((k, v) -> Collections.unmodifiableSet(v));

        Map<Long, CompiledPrompt> promptByNodeId = new HashMap<>();
        Map<String, CompiledPrompt> promptByName = new HashMap<>();
        for (APrompt prompt : prompts) {
            CompiledPrompt compiled = compileSafely(prompt);
            if (compiled == null) {
                continue;
            }
            if (prompt.getNodeId() != null) {
                promptByNodeId.put(prompt.getNodeId(), compiled);
            } else if (StringUtils.hasText(prompt.getName())) {
                promptByName.put(prompt.getName().trim(), compiled);
            }
        }

        Snapshot next = new Snapshot(
                rootNode,
                Collections.unmodifiableList(rootChildren),
                Collections.unmodifiableMap(nodeById),
                Collections.unmodifiableMap(enabledByKey),
                Collections.unmodifiableMap(enabledByFsm),
                Collections.unmodifiableMap(enabledToolsByNodeId),
                Collections.unmodifiableMap(promptByNodeId),
                Collections.unmodifiableMap(promptByName));
        this.snapshot = next;
        this.localVersion.set(targetVersion);
        log.info("[orch] 编排快照已加载：version={} 节点数={} 启用子节点={} 节点提示词={} 系统提示词={}",
                targetVersion, nodes.size(), rootChildren.size(), promptByNodeId.size(), promptByName.size());
        return new LoadResult(next, nodes, mounts, toolByName, prompts);
    }

    /** 启动期可用性体检：只打 ERROR/WARN 日志告警，不阻断服务启动 */
    void validateStartupAvailability(LoadResult loaded) {
        Snapshot snap = loaded.snapshot();
        int errorCount = 0;
        int warnCount = 0;

        if (snap.rootNode() == null) {
            log.error("[orch] 启动校验异常：缺少启用中的根节点（parent_id=0, status=1），对话路由将不可用");
            errorCount++;
        }

        Map<Long, APrompt> promptRowByNodeId = new HashMap<>();
        Map<String, APrompt> promptRowByName = new HashMap<>();
        for (APrompt prompt : loaded.prompts()) {
            if (prompt.getNodeId() != null) {
                promptRowByNodeId.put(prompt.getNodeId(), prompt);
            } else if (StringUtils.hasText(prompt.getName())) {
                promptRowByName.put(prompt.getName().trim(), prompt);
            }
        }

        Map<String, String> fsmOwners = new HashMap<>();
        for (ANode node : loaded.nodes()) {
            boolean enabled = Integer.valueOf(AgentConstants.STATUS_ON).equals(node.getStatus());
            if (!enabled) {
                continue;
            }
            if (StringUtils.hasText(node.getFsmState())) {
                String fsm = node.getFsmState().trim();
                String prev = fsmOwners.putIfAbsent(fsm, node.getNodeKey());
                if (prev != null) {
                    log.error("[orch] 启动校验异常：启用节点存在重复 fsm_state={}（{} 与 {}）", fsm, prev, node.getNodeKey());
                    errorCount++;
                }
            }
            APrompt prompt = promptRowByNodeId.get(node.getId());
            if (prompt == null || !StringUtils.hasText(prompt.getSystemPrompt())
                    || !StringUtils.hasText(prompt.getUserPrompt())) {
                log.error("[orch] 启动校验异常：启用节点缺少有效提示词：nodeKey={} (id={})", node.getNodeKey(), node.getId());
                errorCount++;
                continue;
            }
            APromptCheckDTO check = promptValidator.validate(
                    node.getNodeKey(), true, prompt.getSystemPrompt(), prompt.getUserPrompt());
            if (!check.isValid()) {
                log.error("[orch] 启动校验异常：节点提示词校验不通过：nodeKey={}，原因={}",
                        node.getNodeKey(), String.join("；", check.getErrors()));
                errorCount++;
            } else if (!check.getWarnings().isEmpty()) {
                log.warn("[orch] 启动校验提示：nodeKey={}，{}", node.getNodeKey(), String.join("；", check.getWarnings()));
                warnCount++;
            }
        }

        for (ANodeTool mount : loaded.mounts()) {
            ANode owner = snap.nodeById().get(mount.getNodeId());
            if (owner == null || !Integer.valueOf(AgentConstants.STATUS_ON).equals(owner.getStatus())) {
                continue;
            }
            ATool tool = loaded.toolByName().get(mount.getToolName());
            if (tool == null) {
                log.warn("[orch] 启动校验告警：节点 {} 挂载的工具在工具表不存在：{}", owner.getNodeKey(), mount.getToolName());
                warnCount++;
            } else if (Integer.valueOf(1).equals(tool.getMissing())) {
                log.warn("[orch] 启动校验告警：节点 {} 挂载的工具在代码中已缺失（运行时将忽略）：{}", owner.getNodeKey(), mount.getToolName());
                warnCount++;
            } else if (!Integer.valueOf(AgentConstants.STATUS_ON).equals(tool.getStatus())) {
                log.warn("[orch] 启动校验告警：节点 {} 挂载的工具已停用（运行时将忽略）：{}", owner.getNodeKey(), mount.getToolName());
                warnCount++;
            } else if (!ToolGroup.isMountableGroup(tool.getToolGroup())) {
                log.warn("[orch] 启动校验告警：节点 {} 挂载了不可挂组工具（运行时将忽略）：{}", owner.getNodeKey(), mount.getToolName());
                warnCount++;
            }
        }

        for (String requiredName : REQUIRED_NON_NODE_PROMPTS) {
            APrompt prompt = promptRowByName.get(requiredName);
            if (prompt == null || !StringUtils.hasText(prompt.getSystemPrompt())
                    || !StringUtils.hasText(prompt.getUserPrompt())) {
                log.error("[orch] 启动校验异常：缺少核心系统提示词：name={}", requiredName);
                errorCount++;
                continue;
            }
            APromptCheckDTO check = promptValidator.validate(
                    requiredName, false, prompt.getSystemPrompt(), prompt.getUserPrompt());
            if (!check.isValid()) {
                log.error("[orch] 启动校验异常：系统提示词校验不通过：name={}，原因={}",
                        requiredName, String.join("；", check.getErrors()));
                errorCount++;
            }
        }

        if (errorCount == 0 && warnCount == 0) {
            log.info("[orch] 编排配置启动可用性校验通过");
        } else {
            log.warn("[orch] 编排配置启动可用性校验完成：error={}，warn={}", errorCount, warnCount);
        }
    }

    private CompiledPrompt compileSafely(APrompt prompt) {
        if (!StringUtils.hasText(prompt.getSystemPrompt()) || !StringUtils.hasText(prompt.getUserPrompt())) {
            log.error("[orch] 提示词正文为空，已跳过加载：id={} name={} nodeId={}",
                    prompt.getId(), prompt.getName(), prompt.getNodeId());
            return null;
        }
        try {
            return new CompiledPrompt(
                    prompt.getId(),
                    prompt.getName(),
                    promptValidator.compile(prompt.getSystemPrompt()),
                    promptValidator.compile(prompt.getUserPrompt()));
        } catch (Exception e) {
            log.error("[orch] 提示词模板解析失败，已跳过加载：id={} name={} nodeId={} err={}",
                    prompt.getId(), prompt.getName(), prompt.getNodeId(), e.getMessage());
            return null;
        }
    }

    private ANode fallbackChatNode(Snapshot snap) {
        ANode chat = snap.enabledNodeByFsm().get(AgentConstants.FSM_CHAT);
        return chat != null ? chat : snap.enabledNodeByKey().get(AgentConstants.INTENT_CHAT);
    }

    private boolean isToolEffective(ATool tool) {
        return tool != null
                && Integer.valueOf(AgentConstants.STATUS_ON).equals(tool.getStatus())
                && !Integer.valueOf(1).equals(tool.getMissing())
                && ToolGroup.isMountableGroup(tool.getToolGroup());
    }

    private long safeReadRemoteVersion() {
        try {
            return redisService.getCounter(RedisKeys.ORCH_VERSION);
        } catch (Exception e) {
            log.warn("[orch] 读取 Redis 编排版本号失败（沿用本地缓存版本）：{}", e.getMessage());
            long current = localVersion.get();
            return current < 0 ? 0L : current;
        }
    }

    private void incrementRemoteVersion() {
        try {
            long next = redisService.increment(RedisKeys.ORCH_VERSION);
            log.info("[orch] 编排版本号已递增至 {}", next);
        } catch (Exception e) {
            log.warn("[orch] 递增 Redis 编排版本号失败：{}", e.getMessage());
        }
    }

    public record CompiledPrompt(Long id, String name, PromptTemplate system, PromptTemplate user) {
    }

    record Snapshot(
            ANode rootNode,
            List<ANode> enabledRootChildren,
            Map<Long, ANode> nodeById,
            Map<String, ANode> enabledNodeByKey,
            Map<String, ANode> enabledNodeByFsm,
            Map<Long, Set<String>> enabledToolsByNodeId,
            Map<Long, CompiledPrompt> promptByNodeId,
            Map<String, CompiledPrompt> promptByName) {
    }

    record LoadResult(
            Snapshot snapshot,
            List<ANode> nodes,
            List<ANodeTool> mounts,
            Map<String, ATool> toolByName,
            List<APrompt> prompts) {
    }
}
