package com.weiyi.agent.api.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 管理端用户记忆列表行：会员信息（member 库）与记忆概览（agent 库）拼装，两库不能联表 */
@Data
public class AUserMemoryItemDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long userId;

    /** 会员昵称（member 侧补全） */
    private String nickname;

    /** 会员手机号（明文，由前端掩码展示） */
    private String phone;

    /** 记忆开关状态（没有设置行按默认开启展示） */
    private Boolean enabled;

    /** 记忆笔记最近一次更新时间，没有记录为 null */
    private LocalDateTime noteUpdatedAt;

    /** 记忆笔记是否有内容，没有记录为 null（列表显示「无」） */
    private Boolean noteHasContent;

    /** 深记忆最近一次更新时间，没有记录为 null */
    private LocalDateTime deepUpdatedAt;

    /** 深记忆是否有内容，没有记录为 null（列表显示「无」） */
    private Boolean deepHasContent;

    /** 设置版本（没有设置行为 0） */
    private Integer version;
}
