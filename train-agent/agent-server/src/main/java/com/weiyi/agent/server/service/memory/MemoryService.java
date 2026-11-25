package com.weiyi.agent.server.service.memory;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.entity.AUserMemorySetting;
import com.weiyi.agent.server.mapper.AUserMemorySettingMapper;
import com.weiyi.common.core.exception.ErrorCode;
import com.weiyi.common.core.util.BizAssert;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 账户记忆设置：总开关与纪元。两份记忆文档（深记忆、记忆笔记）的读写见 MemoryDocumentService。
 * 关闭、清空时递增纪元：记忆任务入队时带着当时的纪元，消费与写入前比对，不一致即作废——
 * 防止用户已经关闭或清空的记忆被在途任务写回来。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryService {

    private final AUserMemorySettingMapper settingMapper;

    /** 取设置行，无则初始化（默认开启，纪元 0）；并发初始化冲突时读回已有行 */
    public AUserMemorySetting settingOf(Long userId) {
        AUserMemorySetting setting = settingMapper.selectById(userId);
        if (setting != null) {
            return setting;
        }
        AUserMemorySetting created = new AUserMemorySetting();
        created.setUserId(userId);
        created.setEnabled(AgentConstants.STATUS_ON);
        created.setVersion(0);
        created.setMemoryEpoch(0);
        try {
            settingMapper.insert(created);
            return created;
        } catch (Exception e) {
            AUserMemorySetting existing = settingMapper.selectById(userId);
            if (existing != null) {
                return existing;
            }
            throw new IllegalStateException("记忆设置初始化失败：userId=" + userId, e);
        }
    }

    public boolean enabled(Long userId) {
        return settingOf(userId).getEnabled() == AgentConstants.STATUS_ON;
    }

    /** 只读取设置行、不初始化；没有行时按建表默认口径返回（开启、纪元 0）。供定时扫描这类不该顺手写库的路径使用 */
    public AUserMemorySetting settingOrDefault(Long userId) {
        AUserMemorySetting setting = settingMapper.selectById(userId);
        if (setting != null) {
            return setting;
        }
        AUserMemorySetting defaults = new AUserMemorySetting();
        defaults.setUserId(userId);
        defaults.setEnabled(AgentConstants.STATUS_ON);
        defaults.setVersion(0);
        defaults.setMemoryEpoch(0);
        return defaults;
    }

    /** 记忆任务是否仍然有效：开关开启且纪元与入队时一致 */
    public boolean taskAlive(Long userId, Integer memoryEpoch) {
        AUserMemorySetting setting = settingOrDefault(userId);
        return setting.getEnabled() == AgentConstants.STATUS_ON
                && Objects.equals(setting.getMemoryEpoch(), memoryEpoch);
    }

    /** 更新总开关：enabled 必填且只允许 1/2；version 冲突提示刷新；关闭递增纪元（作废在途记忆任务），开启不递增 */
    @Transactional(rollbackFor = Exception.class)
    public AUserMemorySetting updateSetting(Long userId, Integer enabled, Integer version) {
        BizAssert.isTrue(enabled != null
                && (enabled == AgentConstants.STATUS_ON || enabled == AgentConstants.STATUS_OFF),
                ErrorCode.PARAM_ERROR, "开关取值只允许 1开启 2关闭");
        AUserMemorySetting setting = settingOf(userId);
        BizAssert.isTrue(version != null && version.equals(setting.getVersion()),
                ErrorCode.DATA_CONFLICT, "设置已变更，请刷新后重试");
        setting.setEnabled(enabled);
        setting.setVersion(setting.getVersion() + 1);
        if (enabled != AgentConstants.STATUS_ON) {
            setting.setMemoryEpoch(setting.getMemoryEpoch() + 1);
        }
        settingMapper.updateById(setting);
        return setting;
    }

    /** 递增记忆纪元（清空时调用，作废在途记忆任务）；无设置行先初始化 */
    @Transactional(rollbackFor = Exception.class)
    public int bumpEpoch(Long userId) {
        settingOf(userId);
        settingMapper.update(null, Wrappers.<AUserMemorySetting>lambdaUpdate()
                .eq(AUserMemorySetting::getUserId, userId)
                .setSql("memory_epoch = memory_epoch + 1, version = version + 1"));
        return settingMapper.selectById(userId).getMemoryEpoch();
    }
}
