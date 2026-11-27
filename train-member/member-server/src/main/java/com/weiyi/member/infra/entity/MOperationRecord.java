package com.weiyi.member.infra.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI 写操作幂等记录（member 侧权威）。
 * 同 idempotency_key 最多执行一次：先插 PROCESSING 行占位（唯一键防并发），
 * 执行完成后转 SUCCESS/FAILED 并落业务单号；崩溃恢复按幂等键查询状态。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("m_operation_record")
public class MOperationRecord extends BaseTimeEntity {

    /** 幂等键（AI 工具层 operationId），唯一 */
    private String idempotencyKey;

    /** 操作类型：1 购票 2 退票 */
    private Integer opType;

    private Long memberId;

    /** 0 执行中 1 成功 2 失败 */
    private Integer status;

    /** 业务单号（订单号 / 退款批次号） */
    private String bizNo;

    /** 失败原因码 */
    private String errorCode;

    /** 失败信息/备注 */
    private String message;

    /** 成功结果快照（幂等重放直接返回，不重复执行业务） */
    private String resultJson;
}
