package com.weiyi.agent.server.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.agent.api.dto.ANodePromptReq;
import com.weiyi.agent.api.dto.ANodeReq;
import com.weiyi.agent.api.dto.ANodeTreeDTO;
import com.weiyi.agent.api.dto.APromptCheckDTO;
import com.weiyi.agent.api.dto.APromptCheckReq;
import com.weiyi.agent.api.dto.APromptDTO;
import com.weiyi.agent.api.dto.APromptReq;
import com.weiyi.agent.api.dto.APromptVersionDTO;
import com.weiyi.agent.api.dto.AToolDTO;
import com.weiyi.agent.api.dto.AToolUpdateReq;
import com.weiyi.agent.server.ai.prompt.PromptValidator;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.ToolGroup;
import com.weiyi.agent.server.entity.ANode;
import com.weiyi.agent.server.entity.ANodeTool;
import com.weiyi.agent.server.entity.APrompt;
import com.weiyi.agent.server.entity.APromptVersion;
import com.weiyi.agent.server.entity.ATool;
import com.weiyi.agent.server.mapper.ANodeMapper;
import com.weiyi.agent.server.mapper.ANodeToolMapper;
import com.weiyi.agent.server.mapper.APromptMapper;
import com.weiyi.agent.server.mapper.APromptVersionMapper;
import com.weiyi.agent.server.mapper.AToolMapper;
import com.weiyi.common.core.exception.ErrorCode;
import com.weiyi.common.core.util.BeanCopyUtils;
import com.weiyi.common.core.util.BizAssert;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * AI 编排管理：节点树、工具注册表、提示词的增删改查、保存校验与版本刷新。
 *
 * <p>提示词是节点的衍生表：按 node_id 一对一维护，与节点同一生命周期（节点删除时物理删除），
 * 是否生效跟随节点状态。记忆与其他提示词不属于节点，由代码按 name 查询、SQL 手工新增。
 * 任何写操作事务提交后通过 {@link NodeRegistry#bumpVersion()} 递增 Redis 版本号，多实例即时热重载。
 *
 * <p>节点侧没有受保护节点，结构靠四条校验兜住：根唯一、父节点不能是自身或后代、
 * 停用节点前它的所有下级必须已停用、上级链有停用节点时本节点不能启用（新增直接落成停用）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AOrchestrationService {

    private final ANodeMapper nodeMapper;
    private final ANodeToolMapper nodeToolMapper;
    private final AToolMapper toolMapper;
    private final APromptMapper promptMapper;
    private final APromptVersionMapper promptVersionMapper;
    private final PromptValidator promptValidator;
    private final NodeRegistry nodeRegistry;

    // ==================== 节点树 ====================

    /** 节点树：按 sort_no 排好序后按 parent_id 组装，挂载工具与提示词版本一并带出 */
    public List<ANodeTreeDTO> tree() {
        List<ANode> nodes = nodeMapper.selectList(Wrappers.<ANode>lambdaQuery()
                .orderByAsc(ANode::getSortNo)
                .orderByAsc(ANode::getId));
        Map<Long, APrompt> promptMap = promptMapper.selectList(Wrappers.<APrompt>lambdaQuery()
                        .isNotNull(APrompt::getNodeId))
                .stream()
                .collect(Collectors.toMap(APrompt::getNodeId, prompt -> prompt, (a, b) -> a));
        Map<Long, List<String>> mountMap = new HashMap<>();
        for (ANodeTool mount : nodeToolMapper.selectList(null)) {
            mountMap.computeIfAbsent(mount.getNodeId(), key -> new ArrayList<>()).add(mount.getToolName());
        }

        Map<Long, ANodeTreeDTO> dtoMap = new LinkedHashMap<>();
        for (ANode node : nodes) {
            dtoMap.put(node.getId(), toNodeDTO(node, mountMap.getOrDefault(node.getId(), List.of()),
                    promptMap.get(node.getId())));
        }
        List<ANodeTreeDTO> roots = new ArrayList<>();
        for (ANodeTreeDTO dto : dtoMap.values()) {
            Long parentId = dto.getParentId();
            ANodeTreeDTO parent = parentId == null || parentId == 0L ? null : dtoMap.get(parentId);
            if (parent == null) {
                roots.add(dto);
            } else {
                parent.getChildren().add(dto);
            }
        }
        return roots;
    }

    /**
     * 保存节点：新增与编辑同一接口，工具勾选全量覆盖，提示词按 node_id 维护。
     * 新增节点必须同时给出提示词正文；提示词为空表示只改节点，正文仍要求非空。
     */
    @Transactional
    public void saveNode(ANodeReq req) {
        boolean create = req.getId() == null;
        ANode node = create ? new ANode() : getNode(req.getId());
        String nodeKey = req.getNodeKey().trim();
        Long parentId = req.getParentId() == null ? 0L : req.getParentId();
        int status = req.getStatus() == null ? (create ? AgentConstants.STATUS_ON : node.getStatus()) : req.getStatus();

        // 标识唯一
        Long sameKey = nodeMapper.selectCount(Wrappers.<ANode>lambdaQuery()
                .eq(ANode::getNodeKey, nodeKey)
                .ne(!create, ANode::getId, req.getId()));
        BizAssert.isTrue(sameKey == null || sameKey == 0, ErrorCode.NODE_KEY_EXISTS);

        // 父节点：存在、非自身、非自身后代（防成环）
        ANode parent = null;
        if (parentId != 0L) {
            parent = nodeMapper.selectById(parentId);
            BizAssert.notNull(parent, ErrorCode.NODE_TREE_INVALID, "上级节点不存在");
        }
        if (!create) {
            BizAssert.isTrue(!parentId.equals(req.getId()),
                    ErrorCode.NODE_TREE_INVALID, "上级节点不能是自身");
            if (parent != null) {
                String ancestors = "," + (parent.getAncestors() == null ? "0" : parent.getAncestors()) + ",";
                BizAssert.isTrue(!ancestors.contains("," + req.getId() + ","),
                        ErrorCode.NODE_TREE_INVALID, "上级节点不能是自己的后代");
            }
        }

        // 根唯一：parent_id=0 的节点只能有一个，且树里必须留着一个根
        long rootCount = nodeMapper.selectCount(Wrappers.<ANode>lambdaQuery().eq(ANode::getParentId, 0L));
        boolean wasRoot = !create && Long.valueOf(0L).equals(node.getParentId());
        if (parentId == 0L) {
            BizAssert.isTrue(create ? rootCount == 0 : (wasRoot || rootCount == 0),
                    ErrorCode.NODE_TREE_INVALID, "根节点只能有一个");
        } else {
            BizAssert.isTrue(rootCount - (wasRoot ? 1 : 0) >= 1,
                    ErrorCode.NODE_TREE_INVALID, "不能把唯一的根节点挂到别的节点下");
        }

        int nodeType = req.getNodeType() == null
                ? (create ? 2 : node.getNodeType())
                : req.getNodeType();
        if (parentId == 0L) {
            // 根固定为路由类型：它是路由判定的入口
            nodeType = 1;
        }
        BizAssert.isTrue(nodeType == 1 || nodeType == 2, ErrorCode.PARAM_ERROR, "节点类型只允许 1 路由 2 业务");
        BizAssert.isTrue(status == AgentConstants.STATUS_ON || status == AgentConstants.STATUS_OFF,
                ErrorCode.PARAM_ERROR, "状态只允许 1 启用 2 停用");
        // 上级链有停用节点时不能启用：新增直接落成停用，编辑则拒绝（与「停用前下级必须全停用」对称）
        boolean ancestorDisabled = hasDisabledAncestor(parent);
        if (ancestorDisabled) {
            if (create) {
                status = AgentConstants.STATUS_OFF;
                log.info("上级链存在停用节点，新增节点默认停用：nodeKey={} parentId={}", nodeKey, parentId);
            } else {
                BizAssert.isTrue(status != AgentConstants.STATUS_ON, ErrorCode.NODE_ANCESTOR_DISABLED);
            }
        }
        // 业务节点的说明会作为上级路由的判定依据，必填
        BizAssert.isTrue(nodeType != 2 || StringUtils.hasText(req.getDescription()),
                ErrorCode.PARAM_ERROR, "业务节点必须填写节点说明");
        // 停用节点前，它的下级必须全部停用
        if (!create && status == AgentConstants.STATUS_OFF) {
            BizAssert.isTrue(!hasEnabledDescendant(node.getId()), ErrorCode.NODE_HAS_ENABLED_CHILDREN);
        }
        String fsmState = StringUtils.hasText(req.getFsmState()) ? req.getFsmState().trim() : null;
        if (status == AgentConstants.STATUS_ON && fsmState != null) {
            Long sameFsm = nodeMapper.selectCount(Wrappers.<ANode>lambdaQuery()
                    .eq(ANode::getFsmState, fsmState)
                    .eq(ANode::getStatus, AgentConstants.STATUS_ON)
                    .ne(!create, ANode::getId, req.getId()));
            BizAssert.isTrue(sameFsm == null || sameFsm == 0, ErrorCode.NODE_FSM_DUPLICATE);
        }

        List<String> toolNames = distinctTools(req.getToolNames());
        validateMount(toolNames);

        // 提示词：节点必须有提示词正文；给了就做语法与契约校验，没给就要求库里已有非空正文
        APrompt prompt = create ? null : promptMapper.selectOne(Wrappers.<APrompt>lambdaQuery()
                .eq(APrompt::getNodeId, node.getId()));
        ANodePromptReq promptReq = req.getPrompt();
        if (promptReq != null) {
            BizAssert.isTrue(StringUtils.hasText(promptReq.getSystemPrompt())
                            && StringUtils.hasText(promptReq.getUserPrompt()),
                    ErrorCode.PROMPT_REQUIRED, "提示词正文不能为空");
            promptValidator.assertValid(nodeKey, true, promptReq.getSystemPrompt(), promptReq.getUserPrompt());
        } else {
            BizAssert.isTrue(prompt != null && StringUtils.hasText(prompt.getSystemPrompt())
                            && StringUtils.hasText(prompt.getUserPrompt()),
                    ErrorCode.PROMPT_REQUIRED);
        }

        node.setParentId(parentId);
        node.setAncestors(buildAncestors(parent));
        node.setNodeKey(nodeKey);
        node.setNodeName(req.getNodeName().trim());
        node.setNodeType(nodeType);
        node.setDescription(req.getDescription());
        node.setTriggerWords(req.getTriggerWords());
        node.setInjectMemory(req.getInjectMemory() == null ? 0 : req.getInjectMemory());
        node.setFsmState(fsmState);
        node.setSortNo(req.getSortNo() == null ? 0 : req.getSortNo());
        node.setStatus(status);
        if (create) {
            nodeMapper.insert(node);
        } else {
            nodeMapper.updateById(node);
        }

        // 挂载关系全量覆盖
        nodeToolMapper.delete(Wrappers.<ANodeTool>lambdaQuery().eq(ANodeTool::getNodeId, node.getId()));
        for (String toolName : toolNames) {
            ANodeTool mount = new ANodeTool();
            mount.setNodeId(node.getId());
            mount.setToolName(toolName);
            nodeToolMapper.insert(mount);
        }

        // 提示词与节点同生命周期：名称与类型跟着节点走，正文按请求更新
        if (promptReq != null) {
            saveNodePrompt(node, prompt, promptReq, req.getOperatorId());
        } else if (prompt != null) {
            prompt.setName(node.getNodeName());
            prompt.setPromptType(node.getNodeType());
            promptMapper.updateById(prompt);
        }
        nodeRegistry.bumpVersion();
        log.info("保存节点：id={} nodeKey={} 工具数={} 提示词={}", node.getId(), nodeKey, toolNames.size(),
                promptReq != null);
    }

    /** 删除节点：有下级节点拒绝；提示词与它的历史版本、工具挂载一并删除 */
    @Transactional
    public void deleteNode(Long id) {
        ANode node = getNode(id);
        Long children = nodeMapper.selectCount(Wrappers.<ANode>lambdaQuery().eq(ANode::getParentId, id));
        BizAssert.isTrue(children == null || children == 0, ErrorCode.NODE_HAS_CHILDREN);
        nodeMapper.deleteById(id);
        nodeToolMapper.delete(Wrappers.<ANodeTool>lambdaQuery().eq(ANodeTool::getNodeId, id));

        APrompt prompt = promptMapper.selectOne(Wrappers.<APrompt>lambdaQuery().eq(APrompt::getNodeId, id));
        if (prompt != null) {
            promptVersionMapper.delete(Wrappers.<APromptVersion>lambdaQuery()
                    .eq(APromptVersion::getPromptId, prompt.getId()));
            promptMapper.deleteById(prompt.getId());
        }
        nodeRegistry.bumpVersion();
        log.info("删除节点：id={} nodeKey={} 同时删除提示词={}", id, node.getNodeKey(), prompt != null);
    }

    // ==================== 工具注册表 ====================

    /** 工具全量：可挂与否由工具组白名单推导，另带出当前挂在哪些节点 */
    public List<AToolDTO> tools() {
        List<ATool> tools = toolMapper.selectList(Wrappers.<ATool>lambdaQuery()
                .orderByAsc(ATool::getToolGroup)
                .orderByAsc(ATool::getSortNo));
        Map<Long, String> nodeKeyMap = nodeMapper.selectList(null).stream()
                .collect(Collectors.toMap(ANode::getId, ANode::getNodeKey, (a, b) -> a));
        Map<String, List<String>> mountedBy = new HashMap<>();
        for (ANodeTool mount : nodeToolMapper.selectList(null)) {
            String nodeKey = nodeKeyMap.get(mount.getNodeId());
            if (nodeKey != null) {
                mountedBy.computeIfAbsent(mount.getToolName(), key -> new ArrayList<>()).add(nodeKey);
            }
        }
        return tools.stream().map(tool -> {
            AToolDTO dto = BeanCopyUtils.copy(tool, AToolDTO.class);
            dto.setGroupName(ToolGroup.labelOf(tool.getToolGroup()));
            dto.setMountable(ToolGroup.isMountableGroup(tool.getToolGroup())
                    && !Integer.valueOf(1).equals(tool.getMissing()));
            dto.setNodeKeys(mountedBy.getOrDefault(tool.getToolName(), new ArrayList<>()));
            return dto;
        }).toList();
    }

    /** 改工具：只允许说明与启停，事实列以代码注解为准 */
    public void updateTool(AToolUpdateReq req) {
        ATool tool = toolMapper.selectById(req.getId());
        BizAssert.notNull(tool, ErrorCode.TOOL_NOT_EXISTS);
        if (req.getStatus() != null) {
            BizAssert.isTrue(req.getStatus() == AgentConstants.STATUS_ON || req.getStatus() == AgentConstants.STATUS_OFF,
                    ErrorCode.PARAM_ERROR, "状态只允许 1 启用 2 停用");
            tool.setStatus(req.getStatus());
        }
        if (req.getDescription() != null) {
            tool.setDescription(req.getDescription());
        }
        toolMapper.updateById(tool);
        nodeRegistry.bumpVersion();
        log.info("更新工具：id={} status={}", tool.getId(), tool.getStatus());
    }

    // ==================== 提示词 ====================

    /** 提示词全量：节点提示词与记忆/其他提示词 */
    public List<APromptDTO> prompts() {
        return promptMapper.selectList(Wrappers.<APrompt>lambdaQuery()
                        .orderByAsc(APrompt::getPromptType)
                        .orderByAsc(APrompt::getId))
                .stream()
                .map(prompt -> BeanCopyUtils.copy(prompt, APromptDTO.class))
                .toList();
    }

    /** 按 id 改提示词正文：名称、类型、所属节点不可改；保存即产生新版本 */
    @Transactional
    public void savePrompt(APromptReq req) {
        APrompt prompt = promptMapper.selectById(req.getId());
        BizAssert.notNull(prompt, ErrorCode.PROMPT_NOT_EXISTS);
        BizAssert.isTrue(StringUtils.hasText(req.getSystemPrompt()) && StringUtils.hasText(req.getUserPrompt()),
                ErrorCode.PROMPT_REQUIRED, "提示词正文不能为空");
        validatePromptWithOwner(prompt, req.getSystemPrompt(), req.getUserPrompt());
        prompt.setSystemPrompt(req.getSystemPrompt());
        prompt.setUserPrompt(req.getUserPrompt());
        prompt.setRemark(req.getRemark());
        prompt.setVersion(prompt.getVersion() == null ? 1 : prompt.getVersion() + 1);
        promptMapper.updateById(prompt);
        insertHistory(prompt, req.getOperatorId());
        nodeRegistry.bumpVersion();
        log.info("保存提示词：id={} name={} version={}", prompt.getId(), prompt.getName(), prompt.getVersion());
    }

    /** 校验与样例预览渲染（不入库） */
    public APromptCheckDTO checkPrompt(APromptCheckReq req) {
        boolean nodePrompt = true;
        String contractKey = StringUtils.hasText(req.getNodeKey()) ? req.getNodeKey().trim() : null;
        if (req.getPromptId() != null) {
            APrompt prompt = promptMapper.selectById(req.getPromptId());
            BizAssert.notNull(prompt, ErrorCode.PROMPT_NOT_EXISTS);
            nodePrompt = prompt.getNodeId() != null;
            if (!nodePrompt) {
                contractKey = prompt.getName();
            } else if (!StringUtils.hasText(contractKey)) {
                ANode owner = nodeMapper.selectById(prompt.getNodeId());
                contractKey = owner != null ? owner.getNodeKey() : null;
            }
        } else if (req.getPromptType() != null && req.getPromptType() > 2) {
            nodePrompt = false;
        }
        return promptValidator.validate(contractKey, nodePrompt, req.getSystemPrompt(), req.getUserPrompt());
    }

    /** 提示词历史版本（版本号倒序）；种子写入的首版没有快照，保存过才有 */
    public List<APromptVersionDTO> promptVersions(long promptId) {
        return promptVersionMapper.selectList(Wrappers.<APromptVersion>lambdaQuery()
                        .eq(APromptVersion::getPromptId, promptId)
                        .orderByDesc(APromptVersion::getVersion))
                .stream()
                .map(version -> BeanCopyUtils.copy(version, APromptVersionDTO.class))
                .toList();
    }

    /**
     * 回滚：用指定版本的正文生成一个新版本，名称、类型、所属节点不变。
     * 不删历史，回滚本身也留一条快照；回滚到当前版本没有意义，由前端置灰。
     */
    @Transactional
    public void rollbackPrompt(long promptId, int version, Long operatorId) {
        APrompt prompt = promptMapper.selectById(promptId);
        BizAssert.notNull(prompt, ErrorCode.PROMPT_NOT_EXISTS);
        APromptVersion history = promptVersionMapper.selectOne(Wrappers.<APromptVersion>lambdaQuery()
                .eq(APromptVersion::getPromptId, promptId)
                .eq(APromptVersion::getVersion, version));
        BizAssert.notNull(history, ErrorCode.PROMPT_VERSION_NOT_EXISTS);
        validatePromptWithOwner(prompt, history.getSystemPrompt(), history.getUserPrompt());

        prompt.setSystemPrompt(history.getSystemPrompt());
        prompt.setUserPrompt(history.getUserPrompt());
        prompt.setRemark("回滚自 v" + version);
        prompt.setVersion(prompt.getVersion() == null ? 1 : prompt.getVersion() + 1);
        promptMapper.updateById(prompt);
        insertHistory(prompt, operatorId);
        nodeRegistry.bumpVersion();
        log.info("回滚提示词：id={} 目标版本={} 新版本={}", promptId, version, prompt.getVersion());
    }

    // ==================== 内部方法 ====================

    private ANode getNode(Long id) {
        ANode node = nodeMapper.selectById(id);
        BizAssert.notNull(node, ErrorCode.NODE_NOT_EXISTS);
        return node;
    }

    /** 祖先链：根本身 '0'，其余为父的祖先链 + 父 ID */
    private String buildAncestors(ANode parent) {
        if (parent == null) {
            return "0";
        }
        String ancestors = parent.getAncestors() == null ? "0" : parent.getAncestors();
        return ancestors + "," + parent.getId();
    }

    /** 是否存在启用中的下级节点：按祖先链判断，覆盖所有层级 */
    private boolean hasEnabledDescendant(Long nodeId) {
        String token = "," + nodeId + ",";
        for (ANode other : nodeMapper.selectList(Wrappers.<ANode>lambdaQuery().ne(ANode::getId, nodeId))) {
            String ancestors = "," + (other.getAncestors() == null ? "0" : other.getAncestors()) + ",";
            if (ancestors.contains(token) && Integer.valueOf(AgentConstants.STATUS_ON).equals(other.getStatus())) {
                return true;
            }
        }
        return false;
    }

    /** 上级链（父节点及其所有祖先）是否存在停用节点：父节点为空即根，恒为 false */
    private boolean hasDisabledAncestor(ANode parent) {
        if (parent == null) {
            return false;
        }
        List<Long> ids = new ArrayList<>();
        for (String token : (parent.getAncestors() == null ? "0" : parent.getAncestors()).split(",")) {
            String id = token.trim();
            if (StringUtils.hasText(id) && !"0".equals(id)) {
                ids.add(Long.parseLong(id));
            }
        }
        ids.add(parent.getId());
        Long disabled = nodeMapper.selectCount(Wrappers.<ANode>lambdaQuery()
                .in(ANode::getId, ids)
                .eq(ANode::getStatus, AgentConstants.STATUS_OFF));
        return disabled != null && disabled > 0;
    }

    /** 节点提示词落库：保存即版本号加一，同时写一条历史快照 */
    private void saveNodePrompt(ANode node, APrompt prompt, ANodePromptReq req, Long operatorId) {
        if (prompt == null) {
            prompt = new APrompt();
            prompt.setNodeId(node.getId());
            prompt.setVersion(1);
            prompt.setName(node.getNodeName());
            prompt.setPromptType(node.getNodeType());
            prompt.setSystemPrompt(req.getSystemPrompt());
            prompt.setUserPrompt(req.getUserPrompt());
            prompt.setRemark(req.getRemark());
            promptMapper.insert(prompt);
        } else {
            prompt.setName(node.getNodeName());
            prompt.setPromptType(node.getNodeType());
            prompt.setSystemPrompt(req.getSystemPrompt());
            prompt.setUserPrompt(req.getUserPrompt());
            prompt.setRemark(req.getRemark());
            prompt.setVersion(prompt.getVersion() == null ? 1 : prompt.getVersion() + 1);
            promptMapper.updateById(prompt);
        }
        insertHistory(prompt, operatorId);
    }

    /** 历史快照：只增不改，记下操作人 */
    private void insertHistory(APrompt prompt, Long operatorId) {
        APromptVersion history = new APromptVersion();
        history.setPromptId(prompt.getId());
        history.setVersion(prompt.getVersion());
        history.setSystemPrompt(prompt.getSystemPrompt());
        history.setUserPrompt(prompt.getUserPrompt());
        history.setOperatorId(operatorId);
        promptVersionMapper.insert(history);
    }

    private ANodeTreeDTO toNodeDTO(ANode node, List<String> toolNames, APrompt prompt) {
        ANodeTreeDTO dto = BeanCopyUtils.copy(node, ANodeTreeDTO.class);
        dto.setToolNames(new ArrayList<>(toolNames));
        dto.setChildren(new ArrayList<>());
        dto.setPromptId(prompt == null ? null : prompt.getId());
        dto.setPromptVersion(prompt == null ? null : prompt.getVersion());
        return dto;
    }

    private List<String> distinctTools(List<String> toolNames) {
        if (toolNames == null) {
            return List.of();
        }
        return toolNames.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
    }

    private void validatePromptWithOwner(APrompt prompt, String systemPrompt, String userPrompt) {
        boolean nodePrompt = prompt.getNodeId() != null;
        String contractKey = prompt.getName();
        if (nodePrompt) {
            ANode owner = nodeMapper.selectById(prompt.getNodeId());
            contractKey = owner != null ? owner.getNodeKey() : null;
        }
        promptValidator.assertValid(contractKey, nodePrompt, systemPrompt, userPrompt);
    }

    /** 挂载校验：工具存在、未缺失、所在组在白名单内 */
    private void validateMount(List<String> toolNames) {
        if (toolNames.isEmpty()) {
            return;
        }
        Map<String, ATool> toolMap = toolMapper.selectList(Wrappers.<ATool>lambdaQuery()
                        .in(ATool::getToolName, toolNames))
                .stream()
                .collect(Collectors.toMap(ATool::getToolName, tool -> tool, (a, b) -> a));
        for (String toolName : toolNames) {
            ATool tool = toolMap.get(toolName);
            BizAssert.notNull(tool, ErrorCode.TOOL_NOT_EXISTS, "工具不存在：" + toolName);
            BizAssert.isTrue(!Integer.valueOf(1).equals(tool.getMissing()),
                    ErrorCode.TOOL_NOT_EXISTS, "工具在代码中已不存在：" + toolName);
            BizAssert.isTrue(ToolGroup.isMountableGroup(tool.getToolGroup()),
                    ErrorCode.TOOL_NOT_MOUNTABLE, "该工具不可挂到对话节点：" + toolName);
        }
    }
}
