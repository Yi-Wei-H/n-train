package com.weiyi.agent.server.ai.tool;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.ATool;
import com.weiyi.agent.server.mapper.AToolMapper;
import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 工具注册表启动对账：扫描 Spring 容器里带 {@link Tool} 的方法与数据库 {@code a_tool} 比对。
 *
 * <p>缺行补齐，事实列（toolGroup/displayName/riskLevel/missing）以代码注解为准覆盖；
 * 后台可编辑列（description/status）不碰；代码已删除的工具置 {@code missing=1} 并告警。
 * 对账异常只打日志告警，绝不阻断服务启动。
 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class ToolRegistryReconciler implements ApplicationRunner {

    private final ApplicationContext applicationContext;
    private final AToolMapper toolMapper;
    private final RedisService redisService;

    @Override
    public void run(ApplicationArguments args) {
        try {
            reconcile();
        } catch (Exception e) {
            log.error("[orch] 工具注册表启动对账失败（已忽略，不影响服务启动）", e);
        }
    }

    /** 执行一次代码与 a_tool 的全量对账 */
    public void reconcile() {
        Map<String, ScannedTool> codeTools = scanCodeTools();
        List<ATool> dbTools = toolMapper.selectList(null);
        Map<String, ATool> dbByName = new LinkedHashMap<>();
        for (ATool dbTool : dbTools) {
            dbByName.put(dbTool.getToolName(), dbTool);
        }

        boolean changed = false;
        int inserted = 0;
        int updated = 0;
        int markedMissing = 0;

        for (ScannedTool scanned : codeTools.values()) {
            ATool existing = dbByName.get(scanned.toolName());
            if (existing == null) {
                insertOrUpdateOnConflict(scanned);
                inserted++;
                changed = true;
            } else if (needsFactSync(existing, scanned)) {
                applyFacts(existing, scanned);
                toolMapper.updateById(existing);
                updated++;
                changed = true;
            }
        }

        for (ATool dbTool : dbTools) {
            if (!codeTools.containsKey(dbTool.getToolName()) && !Integer.valueOf(1).equals(dbTool.getMissing())) {
                dbTool.setMissing(1);
                toolMapper.updateById(dbTool);
                markedMissing++;
                changed = true;
                log.warn("[orch] 工具在代码中已不存在，已标记 missing=1：toolName={}", dbTool.getToolName());
            }
        }

        if (changed) {
            try {
                redisService.increment(RedisKeys.ORCH_VERSION);
            } catch (Exception e) {
                log.warn("[orch] 工具对账后递增编排版本号失败：{}", e.getMessage());
            }
        }
        log.info("[orch] 工具注册表启动对账完成：代码工具={}，新增={}，同步事实={}，标记缺失={}",
                codeTools.size(), inserted, updated, markedMissing);
    }

    /** 扫描容器中所有带 @Tool 与 @ToolMeta 的方法 */
    Map<String, ScannedTool> scanCodeTools() {
        Map<String, ScannedTool> result = new LinkedHashMap<>();
        for (String beanName : applicationContext.getBeanDefinitionNames()) {
            Object bean;
            try {
                bean = applicationContext.getBean(beanName);
            } catch (Exception e) {
                continue;
            }
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            if (targetClass == null || targetClass.getPackageName().startsWith("org.springframework")) {
                continue;
            }
            ReflectionUtils.doWithMethods(targetClass, method -> collectTool(targetClass, method, result),
                    method -> !method.isBridge() && !method.isSynthetic());
        }
        return result;
    }

    private void collectTool(Class<?> targetClass, Method method, Map<String, ScannedTool> result) {
        Tool toolAnn = AnnotatedElementUtils.findMergedAnnotation(method, Tool.class);
        if (toolAnn == null) {
            return;
        }
        String toolName = StringUtils.hasText(toolAnn.name()) ? toolAnn.name().trim() : method.getName();
        ToolMeta meta = AnnotatedElementUtils.findMergedAnnotation(method, ToolMeta.class);
        if (meta == null) {
            log.warn("[orch] @Tool 方法缺少 @ToolMeta 注解，跳过对账：{}.{} (toolName={})",
                    targetClass.getSimpleName(), method.getName(), toolName);
            return;
        }
        if (result.containsKey(toolName)) {
            log.warn("[orch] 检测到重复的工具名 {}，保留首次扫描结果", toolName);
            return;
        }
        result.put(toolName, new ScannedTool(
                toolName,
                meta.group().code(),
                meta.displayName(),
                meta.riskLevel(),
                meta.sortNo()));
    }

    private void insertOrUpdateOnConflict(ScannedTool scanned) {
        ATool entity = new ATool();
        entity.setToolName(scanned.toolName());
        entity.setStatus(AgentConstants.STATUS_ON);
        applyFacts(entity, scanned);
        try {
            toolMapper.insert(entity);
            log.info("[orch] 工具对账补行：toolName={} group={}", scanned.toolName(), scanned.toolGroup());
        } catch (DuplicateKeyException e) {
            ATool existing = toolMapper.selectOne(Wrappers.<ATool>lambdaQuery()
                    .eq(ATool::getToolName, scanned.toolName()));
            if (existing != null && needsFactSync(existing, scanned)) {
                applyFacts(existing, scanned);
                toolMapper.updateById(existing);
            }
        }
    }

    private boolean needsFactSync(ATool existing, ScannedTool scanned) {
        return !Objects.equals(existing.getToolGroup(), scanned.toolGroup())
                || !Objects.equals(existing.getDisplayName(), scanned.displayName())
                || !Objects.equals(existing.getRiskLevel(), scanned.riskLevel())
                || !Objects.equals(existing.getSortNo(), scanned.sortNo())
                || !Integer.valueOf(0).equals(existing.getMissing());
    }

    /** 只覆盖代码事实列，description 与 status 保留管理端设置 */
    private void applyFacts(ATool target, ScannedTool scanned) {
        target.setToolGroup(scanned.toolGroup());
        target.setDisplayName(scanned.displayName());
        target.setRiskLevel(scanned.riskLevel());
        target.setSortNo(scanned.sortNo());
        target.setMissing(0);
    }

    record ScannedTool(String toolName, String toolGroup, String displayName, int riskLevel, int sortNo) {
    }
}
