package com.weiyi.common.mq.event;

import lombok.Data;

import java.io.Serializable;

/**
 * 退款批次执行驱动事件（退票异步受理）：受理成功后投递触发执行（入账+确认），
 * 执行失败按重试次数递增档位重投；只携带 batchNo，金额/乘车人以批次行为准，
 * 全链幂等键即 batchNo（钱包流水 biz_no、confirm 重试、重试计数条件更新）。
 */
@Data
public class RefundRetryEvent implements Serializable {

    private String batchNo;
}
