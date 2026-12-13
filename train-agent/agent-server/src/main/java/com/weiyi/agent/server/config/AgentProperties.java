package com.weiyi.agent.server.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@ConfigurationProperties(prefix = "ntrain.agent")
public class AgentProperties {

    // 默认温度
    private Double temperature = 0.2;

    // Anthropic 必填 max_tokens 的兜底值
    private Integer defaultAnthropicMaxTokens = 4096;

    // 向量维度
    private Integer dimensions = 1024;

    // 记忆中历史消息数量
    private Integer messageCount = 20;

    // 会话工作记忆（FSM 状态/工具引用/待确认单镜像）：TTL 分钟数，随读写滑动续期
    private Memory memory = new Memory();

    // 写操作确认摘要有效期（分钟），独立计时，不随工作记忆 TTL 续期延长
    private Confirm confirm = new Confirm();

    // 会话生命周期：72h 翻篇与主回复占用回收
    private Conversation conversation = new Conversation();

    // 主回复流：SSE 连接超时
    private Chat chat = new Chat();

    // 输入与内容安全：高危拒答词、SafeGuard 敏感词、输入上限
    private Security security = new Security();

    // 意图路由：置信阈值与路由上下文轮数
    private Router router = new Router();

    /** AI 编排配置（提示词变量契约等，支持 Nacos 动态配置与扩展） */
    private Orchestration orchestration = new Orchestration();

    @Data
    public static class Memory {

        /** 工作记忆 TTL（分钟），过期整体失效、FSM 回 IDLE */
        private Integer workTtlMinutes = 30;

        /** 对话内“记住X”的单条正文最大长度（字符）；整篇文档的上限见 noteMaxLength / deepMaxLength */
        private Integer maxContentLength = 200;

        /** 结构化输出总尝试次数（首次 + 修复重试） */
        private Integer structuredMaxAttempts = 2;

        /** 更新记忆笔记的轮数：可分析且未整理的用户轮累计到多少轮，触发一次笔记更新 */
        private Integer noteUpdateThresholdRounds = 20;

        /** 记忆笔记字符上限 */
        private Integer noteMaxLength = 3000;

        /** 深记忆字符上限 */
        private Integer deepMaxLength = 1500;

        /** 新深记忆长度低于旧深记忆的这个比例时，工具先退回复核一次（旧文档为空不比较） */
        private Double deepShrinkRatio = 0.5;

        /** dream 总开关，用于灰度或应急停用 */
        private Boolean dreamEnabled = true;

        /** 触发 dream 的最少可分析新消息数（按用户轮计） */
        private Integer dreamMinNewRounds = 3;

        /** 同一用户两次 dream 的最小间隔（小时），自上次 dream 成功起算 */
        private Integer dreamMinIntervalHours = 6;

        /** dream 第一阶段每批最多读的轮数，超过就分批；不大于 0 时启动失败 */
        private Integer dreamBatchRounds = 200;

        /** dream 模型调用失败后的重试次数：第一阶段每批、第二阶段各适用；仍失败按降级处理（该批不产出/本次不更新深记忆），dream 位置照常前移；小于 0 时启动失败 */
        private Integer dreamCallRetries = 1;

        /** “忘掉X / 禁止X”的常见词表：消息以其中任一词开头即识别为遗忘指令 */
        private List<String> forgetKeywords = List.of("忘掉", "忘记", "不要再记", "不要再用", "禁止", "禁用");

        /** 笔记更新使用的文字模型 id；空=跟随当前启用的文字模型 */
        private Long noteModelId;

        /** dream 使用的文字模型 id；空=跟随当前启用的文字模型 */
        private Long dreamModelId;
    }

    @Data
    public static class Confirm {

        /** 确认摘要有效期（分钟） */
        private Integer ttlMinutes = 5;
    }

    @Data
    public static class Conversation {

        /** 空闲翻篇阈值（小时）：距上次有效交互超过该值翻篇旧会话（打开页面惰性判定 + 发送兜底判定） */
        private Integer idleTimeoutHours = 72;

        /** 主回复占用超时（秒）：超过视为孤儿占用回收，允许新请求（实例崩溃兜底） */
        private Integer busyExpireSeconds = 180;

        /** 首轮标题流内探测周期（毫秒） */
        private Integer titleProbeIntervalMillis = 2500;

        /** 首轮标题流内探测最长持续（毫秒），超时停测由 done/前端轮询兜底 */
        private Integer titleProbeMaxMillis = 30000;
    }

    @Data
    public static class Chat {

        /** 主回复 SSE 流超时（毫秒）：思考型模型长回复超过一分钟属常态；超时只关连接，落库与回执仍按流回调收尾 */
        private Long sseTimeoutMillis = 180_000L;
    }

    @Data
    public static class Router {

        /** 路由置信阈值：低于该值按 clarify 澄清 */
        private Double confidenceThreshold = 0.6;

        /** 路由 user 模板喂入的近期消息轮数（上下文最小化，不喂全量历史） */
        private Integer routerMessageCount = 6;
    }

    @Data
    public static class Security {

        /** 高危/敏感默认词表：入口拒答与模型层兜底共用同一份，安全评审只维护这一处（Nacos 可分别覆盖） */
        public static final List<String> DEFAULT_RISK_WORDS = List.of(
                "赌博", "色情", "暴恐", "枪支买卖", "毒品", "洗钱", "诈骗教程");

        /** 高危拒答词：命中直接拒绝，不建会话不调主模型 */
        private List<String> highRiskWords = DEFAULT_RISK_WORDS;

        /** SafeGuardAdvisor 敏感词：命中返回固定安全回复（不回放历史的模型调用输入兜底） */
        private List<String> sensitiveWords = DEFAULT_RISK_WORDS;

        /** SafeGuard 命中后的固定安全回复 */
        private String safeguardResponse = "抱歉，我只能协助车票与出行相关的请求。";

        /** 单条用户输入最大长度（字符） */
        private Integer maxInputLength = 2000;

        /** AI 接口请求体最大字节数 */
        private Integer maxRequestBodyBytes = 32768;
    }

    @Data
    public static class Orchestration {

        /**
         * 提示词变量契约（key 为 node_key 或非节点提示词 name）。
         * 先在后台新建节点，再在 Nacos 补充契约并重启后即可接入引擎。
         */
        private Map<String, PromptContract> promptContracts = defaultPromptContracts();

        private static Map<String, PromptContract> defaultPromptContracts() {
            Map<String, PromptContract> map = new LinkedHashMap<>();
            map.put("root", PromptContract.of(
                    List.of(), List.of(),
                    List.of("sessionState", "historyMessages", "userContent"),
                    List.of("historyMessages", "userContent"),
                    true));
            map.put("chat", PromptContract.of(
                    List.of(), List.of(),
                    List.of("longTermMemory", "conversationSummary", "historyMessages", "cardData", "userContent"),
                    List.of("historyMessages", "userContent"),
                    false));
            map.put("ticket_query", PromptContract.of(
                    List.of(), List.of(),
                    List.of("currentDate", "longTermMemory", "taskState", "historyMessages", "userContent"),
                    List.of("historyMessages", "userContent"),
                    false));
            map.put("ticket_buy", PromptContract.of(
                    List.of(), List.of(),
                    List.of("currentDate", "longTermMemory", "taskState", "historyMessages", "userContent"),
                    List.of("historyMessages", "userContent"),
                    false));
            map.put("ticket_refund", PromptContract.of(
                    List.of(), List.of(),
                    List.of("currentDate", "taskState", "historyMessages", "userContent"),
                    List.of("historyMessages", "userContent"),
                    false));
            map.put("clarify", PromptContract.of(
                    List.of(), List.of(),
                    List.of("historyMessages", "userContent"),
                    List.of("historyMessages", "userContent"),
                    false));
            map.put("rag_question", PromptContract.of(
                    List.of(), List.of(),
                    List.of("knowledgeSegments", "historyMessages", "userContent"),
                    List.of("historyMessages", "userContent"),
                    false));
            map.put("task-switch", PromptContract.of(
                    List.of(), List.of(),
                    List.of("currentState", "taskSummary", "historyMessages", "userContent"),
                    List.of("currentState", "historyMessages", "userContent"),
                    true));
            map.put("title-naming", PromptContract.of(
                    List.of(), List.of(),
                    List.of("firstInput"),
                    List.of("firstInput"),
                    false));
            map.put("memory-note-update", PromptContract.of(
                    List.of("noteMaxLength"), List.of(),
                    List.of("currentDate", "triggerNote", "oldNote", "deepMemory", "newRounds"),
                    List.of("oldNote", "newRounds"),
                    false));
            map.put("memory-dream-distill", PromptContract.of(
                    List.of(), List.of(),
                    List.of("currentDate", "batchInfo", "memoryNote", "newRounds"),
                    List.of("newRounds"),
                    false));
            map.put("memory-dream-restructure", PromptContract.of(
                    List.of("deepMaxLength", "noteMaxLength"), List.of(),
                    List.of("currentDate", "distillate", "deepMemory", "memoryNote"),
                    List.of("distillate", "deepMemory"),
                    false));
            return map;
        }
    }

    @Data
    public static class PromptContract {

        /** system 提示词允许使用的变量 */
        private List<String> systemAllowed = List.of();

        /** system 提示词必须包含的变量 */
        private List<String> systemRequired = List.of();

        /** user 提示词允许使用的变量 */
        private List<String> userAllowed = List.of();

        /** user 提示词必须包含的变量 */
        private List<String> userRequired = List.of();

        /** 是否结构化输出（schema 由代码追加） */
        private boolean structuredOutput;

        public static PromptContract of(List<String> systemAllowed, List<String> systemRequired,
                                        List<String> userAllowed, List<String> userRequired,
                                        boolean structuredOutput) {
            PromptContract contract = new PromptContract();
            contract.setSystemAllowed(systemAllowed);
            contract.setSystemRequired(systemRequired);
            contract.setUserAllowed(userAllowed);
            contract.setUserRequired(userRequired);
            contract.setStructuredOutput(structuredOutput);
            return contract;
        }
    }
}
