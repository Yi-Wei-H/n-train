package com.weiyi.agent.api.dto;

import lombok.Data;

import java.io.Serializable;

/** 管理端用户记忆视图：两份文档 + 开关状态（只读展示，管理员唯一动作是分别清空） */
@Data
public class AUserMemoryViewDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long userId;

    /** 深记忆（人物画像与已确定的事），没有记录为空文档 */
    private AUserMemoryDocDTO deep;

    /** 记忆笔记（近期可能需要的事与待验证的事），没有记录为空文档 */
    private AUserMemoryDocDTO note;

    /** 记忆开关状态（仅用户本人可切换，管理端只读展示） */
    private Boolean enabled;

    /** 会员手机号（明文，由 admin 侧调 member 服务补全后由前端掩码展示） */
    private String phone;

    /** 会员昵称（由 admin 侧调 member 服务补全） */
    private String nickname;
}
