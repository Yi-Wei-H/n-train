package com.weiyi.task.job;

import com.weiyi.business.api.api.OrderApi;
import lombok.extern.slf4j.Slf4j;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 退款卡死兜底扫描（退票异步受理，10 分钟一轮）：扫描 status=0 卡住批次，
 * 未达重试上限的重驱动（覆盖 MQ 发送失败/消费者挂/死信），穷尽或超退款承诺边界的置失败终态。
 * 与 RefundConfirmSweepJob（钱包流水锚点，补"入账成功但确认中断"）职责互补。
 * 注意：Quartz 实例化不支持构造注入，必须用字段注入。
 */
@Slf4j
public class RefundStuckSweepJob extends TraceIdJob {

    @Autowired
    private OrderApi orderApi;

    @Override
    protected void handle(JobExecutionContext context) {
        try {
            int handled = orderApi.sweepRefundStuck();
            if (handled > 0) {
                log.info("退款卡死兜底：本次处理 {} 个批次", handled);
            }
        } catch (Exception e) {
            log.warn("退款卡死兜底异常: {}", e.getMessage());
        }
    }

    @Override
    protected String getJobName() {
        return "退款卡死兜底扫描";
    }
}
