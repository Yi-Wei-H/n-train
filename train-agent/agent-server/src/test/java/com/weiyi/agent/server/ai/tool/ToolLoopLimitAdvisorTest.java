package com.weiyi.agent.server.ai.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 工具循环上限：框架自带的工具循环没有迭代上限，这里必须在超过往返次数时终止整次调用 */
class ToolLoopLimitAdvisorTest {

    @Test
    @DisplayName("往返不超过上限：原样放行")
    void withinLimitPassesThrough() {
        ToolLoopLimitAdvisor advisor = new ToolLoopLimitAdvisor(3);

        assertNull(advisor.doAfterCall(null, null));
        assertNull(advisor.doAfterCall(null, null));
        assertNull(advisor.doAfterCall(null, null));
    }

    @Test
    @DisplayName("超过上限：第（上限 + 1）次模型往返即抛异常")
    void overLimitThrows() {
        ToolLoopLimitAdvisor advisor = new ToolLoopLimitAdvisor(2);

        advisor.doAfterCall(null, null);
        advisor.doAfterCall(null, null);
        assertThrows(IllegalStateException.class, () -> advisor.doAfterCall(null, null));
    }
}
