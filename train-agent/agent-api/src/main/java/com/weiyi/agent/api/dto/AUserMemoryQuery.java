package com.weiyi.agent.api.dto;

import com.weiyi.common.core.result.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 管理端用户记忆列表查询（member 侧分页，记忆信息批量补全） */
@Data
@EqualsAndHashCode(callSuper = true)
public class AUserMemoryQuery extends PageQuery {

    /** 用户 id（可选筛选，精确） */
    private Long userId;

    /** 昵称（可选筛选，模糊） */
    private String nickname;

    /** 手机号（可选筛选，模糊） */
    private String phone;
}
