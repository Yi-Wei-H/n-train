package com.weiyi.agent.api.dto;

import lombok.Data;

import java.io.Serializable;

/** 记忆开关设置：管理端切换后返回的最新值（供下次展示与乐观锁参照） */
@Data
public class AUserMemorySettingDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long userId;

    /** 总开关：1开启 2关闭 */
    private Integer enabled;

    /** 设置版本（用户端带乐观锁切换时用） */
    private Integer version;
}
