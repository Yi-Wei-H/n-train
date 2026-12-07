package com.weiyi.agent.server.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.agent.api.dto.ANodePromptReq;
import com.weiyi.agent.api.dto.ANodeReq;
import com.weiyi.agent.api.dto.ANodeTreeDTO;
import com.weiyi.agent.api.dto.APromptDTO;
import com.weiyi.agent.api.dto.APromptReq;
import com.weiyi.agent.api.dto.AToolDTO;
import com.weiyi.agent.api.dto.AToolUpdateReq;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.constant.ToolGroups;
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
 * AI 编排管理：节点树、工具注册表、提示词的增删改查与保存校验。
 *
 * <p>配置只落在库里，引擎按配置执行由后续步骤接入；本类不读缓存也不刷新运行时。
 * 四类约束在这里兜住：节点树结构（根唯一、防成环、受保护节点）、工具挂载（组白名单、写类协议一致）、
 * 提示词版本（保存即新版本，历史只增不改）。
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

    // ==================== 节点树 ====================

    /** 节点树：按 sort_no 排好序后按 parent_id 组装，挂载工具、确认协议、提示词来源一并带出 */
    public List<ANodeTreeDTO> tree() {
        List<ANode> nodes = nodeMapper.selectList(Wrappers.<ANode>lambdaQuery()
                .orderByAsc(ANode::getSortNo)
                .orderByAsc(ANode::getId));
        Map<String, APrompt> promptMap = promptMapper.selectList(null).stream()
                .collect(Collectors.toMap(APrompt::getPromptKey, prompt -> prompt, (a, b) -> a));
        Map<Long, List<String>> mountMap = new HashMap<>();
        for (ANodeTool mount : nodeToolMapper.selectList(null)) {
            mountMap.computeIfAbsent(mount.getNodeId(), key -> new ArrayList<>()).add(mount.getToolName());
        }

        Map<Long, ANodeTreeDTO> dtoMap = new LinkedHashMap<>();
        for (ANode node : nodes) {
            dtoMap.put(node.getId(), toNodeDTO(node, mountMap.getOrDefault(node.getId(), List.of()), promptMap));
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
     * 保存节点：新增与编辑同一接口，工具勾选全量覆盖。
     * 父节点改为自己的后代会被拒绝（防成环），受保护节点不能改标识或停用。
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

        // 受保护节点：标识不可改、不可停用
        if (!create && ToolGroups.isProtectedNode(node.getNodeKey())) {
            BizAssert.isTrue(node.getNodeKey().equals(nodeKey), ErrorCode.NODE_PROTECTED, "内置节点的标识不可修改");
            BizAssert.isTrue(status != AgentConstants.STATUS_OFF, ErrorCode.NODE_PROTECTED, "内置节点不可停用");
        }

        // 父节点合法性：存在、非自身、非自身后代
        ANode parent = null;
        if (parentId != 0L) {
            parent = nodeMapper.selectById(parentId);
            BizAssert.notNull(parent, ErrorCode.NODE_TREE_INVALID, "上级节点不存在");
        }
        BizAssert.isTrue(!create ? !parentId.equals(req.getId()) : true,
                ErrorCode.NODE_TREE_INVALID, "上级节点不能是自身");
        if (parent != null && !create) {
            String ancestors = "," + (parent.getAncestors() == null ? "0" : parent.getAncestors()) + ",";
            BizAssert.isTrue(!ancestors.contains("," + req.getId() + ","),
                    ErrorCode.NODE_TREE_INVALID, "上级节点不能是自己的后代");
        }
        if (ToolGroups.NODE_ROOT.equals(nodeKey)) {
            BizAssert.isTrue(parentId == 0L, ErrorCode.NODE_TREE_INVALID, "根节点不能有上级节点");
        } else {
            BizAssert.isTrue(parentId != 0L, ErrorCode.NODE_TREE_INVALID, "非根节点必须有上级节点");
        }

        int nodeType = req.getNodeType() == null
                ? (create ? 2 : node.getNodeType())
                : req.getNodeType();
        if (ToolGroups.NODE_ROOT.equals(nodeKey)) {
            nodeType = 1;
        }
        BizAssert.isTrue(nodeType == 1 || nodeType == 2, ErrorCode.PARAM_ERROR, "节点类型只允许 1 路由 2 业务");
        BizAssert.isTrue(status == AgentConstants.STATUS_ON || status == AgentConstants.STATUS_OFF,
                ErrorCode.PARAM_ERROR, "状态只允许 1 启用 2 停用");
        // 业务节点的说明会作为上级路由的判定依据，必填
        BizAssert.isTrue(nodeType != 2 || StringUtils.hasText(req.getDescription()),
                ErrorCode.PARAM_ERROR, "业务节点必须填写节点说明");

        List<String> toolNames = distinctTools(req.getToolNames());
        validateMount(toolNames);

        node.setParentId(parentId);
        node.setAncestors(buildAncestors(parent));
        node.setNodeKey(nodeKey);
        node.setNodeName(req.getNodeName().trim());
        node.setNodeType(nodeType);
        node.setPromptKey(req.getPromptKey());
        node.setDescription(req.getDescription());
        node.setTriggerWords(req.getTriggerWords());
        node.setInjectMemory(req.getInjectMemory() == null ? 0 : req.getInjectMemory());
        node.setFsmState(req.getFsmState());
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

        // 同一请求里带来的提示词
        if (req.getPrompt() != null) {
            BizAssert.notBlank(node.getPromptKey(), ErrorCode.PARAM_ERROR, "保存提示词前请先填写提示词标识");
            ANodePromptReq prompt = req.getPrompt();
            upsertPrompt(node.getPromptKey(), node.getNodeName(), prompt.getSystemPrompt(),
                    prompt.getUserPrompt(), AgentConstants.STATUS_ON, prompt.getRemark());
        }
        log.info("保存节点：id={} nodeKey={} 工具数={} 提示词={}", node.getId(), nodeKey, toolNames.size(),
                req.getPrompt() != null);
    }

    /** 删除节点：受保护节点与有子节点的节点拒绝 */
    @Transactional
    public void deleteNode(Long id) {
        ANode node = getNode(id);
        BizAssert.isTrue(!ToolGroups.isProtectedNode(node.getNodeKey()), ErrorCode.NODE_PROTECTED, "内置节点不可删除");
        Long children = nodeMapper.selectCount(Wrappers.<ANode>lambdaQuery().eq(ANode::getParentId, id));
        BizAssert.isTrue(children == null || children == 0, ErrorCode.NODE_HAS_CHILDREN);
        nodeMapper.deleteById(id);
        nodeToolMapper.delete(Wrappers.<ANodeTool>lambdaQuery().eq(ANodeTool::getNodeId, id));
        log.info("删除节点：id={} nodeKey={}", id, node.getNodeKey());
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
            dto.setMountable(ToolGroups.isMountableGroup(tool.getToolGroup())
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
        log.info("更新工具：id={} status={}", tool.getId(), tool.getStatus());
    }

    // ==================== 提示词 ====================

    /** 提示词全量（含未挂节点的场景） */
    public List<APromptDTO> prompts() {
        return promptMapper.selectList(Wrappers.<APrompt>lambdaQuery()
                        .orderByAsc(APrompt::getId))
                .stream()
                .map(prompt -> BeanCopyUtils.copy(prompt, APromptDTO.class))
                .toList();
    }

    /** 单独保存提示词：保存即产生新版本 */
    @Transactional
    public void savePrompt(APromptReq req) {
        BizAssert.isTrue(req.getStatus() == null
                        || req.getStatus() == AgentConstants.STATUS_ON
                        || req.getStatus() == AgentConstants.STATUS_OFF,
                ErrorCode.PARAM_ERROR, "状态只允许 1 生效 2 停用");
        upsertPrompt(req.getPromptKey().trim(), req.getSceneName().trim(), req.getSystemPrompt(),
                req.getUserPrompt(),
                req.getStatus() == null ? AgentConstants.STATUS_ON : req.getStatus(),
                req.getRemark());
    }

    /** 提示词落库：版本号加一，同时写一条历史快照（历史只增不改） */
    private void upsertPrompt(String promptKey, String sceneName, String systemPrompt,
                              String userPrompt, int status, String remark) {
        APrompt prompt = promptMapper.selectOne(Wrappers.<APrompt>lambdaQuery()
                .eq(APrompt::getPromptKey, promptKey));
        int nextVersion = prompt == null || prompt.getVersion() == null ? 1 : prompt.getVersion() + 1;
        if (prompt == null) {
            prompt = new APrompt();
            prompt.setPromptKey(promptKey);
            prompt.setSceneName(sceneName);
            prompt.setSystemPrompt(systemPrompt);
            prompt.setUserPrompt(userPrompt);
            prompt.setVersion(nextVersion);
            prompt.setStatus(status);
            prompt.setRemark(remark);
            promptMapper.insert(prompt);
        } else {
            prompt.setSceneName(sceneName);
            prompt.setSystemPrompt(systemPrompt);
            prompt.setUserPrompt(userPrompt);
            prompt.setVersion(nextVersion);
            prompt.setStatus(status);
            prompt.setRemark(remark);
            promptMapper.updateById(prompt);
        }

        APromptVersion history = new APromptVersion();
        history.setPromptKey(promptKey);
        history.setVersion(nextVersion);
        history.setSystemPrompt(systemPrompt);
        history.setUserPrompt(userPrompt);
        promptVersionMapper.insert(history);
        log.info("保存提示词：promptKey={} version={}", promptKey, nextVersion);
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

    private ANodeTreeDTO toNodeDTO(ANode node, List<String> toolNames, Map<String, APrompt> promptMap) {
        ANodeTreeDTO dto = BeanCopyUtils.copy(node, ANodeTreeDTO.class);
        dto.setToolNames(new ArrayList<>(toolNames));
        dto.setChildren(new ArrayList<>());
        dto.setBuiltin(ToolGroups.isProtectedNode(node.getNodeKey()));

        APrompt prompt = node.getPromptKey() == null ? null : promptMap.get(node.getPromptKey());
        if (prompt == null) {
            dto.setPromptSource("内置");
        } else if (Integer.valueOf(AgentConstants.STATUS_ON).equals(prompt.getStatus())) {
            dto.setPromptSource("库内 v" + prompt.getVersion());
            dto.setPromptVersion(prompt.getVersion());
        } else {
            dto.setPromptSource("库内已停用，回落内置");
            dto.setPromptVersion(prompt.getVersion());
        }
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
            BizAssert.isTrue(ToolGroups.isMountableGroup(tool.getToolGroup()),
                    ErrorCode.TOOL_NOT_MOUNTABLE, "该工具不可挂到对话节点：" + toolName);
        }
    }
}
