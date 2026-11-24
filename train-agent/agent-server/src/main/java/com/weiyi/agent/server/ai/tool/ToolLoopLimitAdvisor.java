package com.weiyi.agent.server.ai.tool;

import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.model.tool.ToolCallingManager;

/**
 * 带往返上限的工具循环 advisor。Spring AI 的工具循环在 ToolCallingAdvisor 里，模型反复调用工具时没有迭代上限，
 * 差模型可能无限往返烧 token；挂上本 advisor 后框架不再自动注册自带的那个（同一请求只允许一个工具 advisor）。
 * 模型往返超过上限即抛异常终止整次调用，由调用方按失败处理；已经落地的工具写入不回滚。
 * 实例随请求创建，不跨请求共享。
 */
public final class ToolLoopLimitAdvisor extends ToolCallingAdvisor {

    private final int maxCalls;

    private int calls;

    /**
     * @param maxCalls 单次调用里最多允许的模型往返次数（含最后一次不带工具调用的收尾）
     */
    public ToolLoopLimitAdvisor(int maxCalls) {
        super(ToolCallingManager.builder().build(), DEFAULT_TOOL_EXECUTION_ELIGIBILITY_CHECKER,
                DEFAULT_ORDER, true);
        this.maxCalls = maxCalls;
    }

    @Override
    protected ChatClientResponse doAfterCall(ChatClientResponse chatClientResponse, CallAdvisorChain callAdvisorChain) {
        if (++calls > maxCalls) {
            throw new IllegalStateException("工具调用往返超过单次上限 " + maxCalls + " 次，已终止本次调用");
        }
        return chatClientResponse;
    }
}
