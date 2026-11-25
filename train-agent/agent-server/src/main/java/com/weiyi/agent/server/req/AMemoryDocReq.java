package com.weiyi.agent.server.req;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 直接编辑一份记忆文档（整篇 md）：客户端不能设置版本以外的元数据；提交空内容即清空该文档 */
@Data
public class AMemoryDocReq {

    /** 客户端读到的那一版（没有记录时为 0），冲突提示刷新 */
    @NotNull(message = "版本不能为空")
    private Integer version;

    /** 文档全文；空表示清空 */
    private String content;
}
