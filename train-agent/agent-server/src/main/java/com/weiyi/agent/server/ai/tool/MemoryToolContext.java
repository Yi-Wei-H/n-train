package com.weiyi.agent.server.ai.tool;

import org.springframework.ai.chat.model.ToolContext;

/**
 * 记忆任务的会话上下文：记忆 AI 发起调用时经 toolContext 传给记忆工具，由框架注入、不进模型 schema。
 * 账户身份只从这里取，模型无法伪造身份或操作他人记忆；同时承载一次调用的会话态——
 * 模型当前掌握的文档版本（乐观锁比对基准）、本次读到的整理位置、各文档是否提交过 / 是否写入成功、
 * 长度骤减是否已复核、工具是否出过错。
 * 一次模型调用创建一个实例，不跨调用共享。
 */
public final class MemoryToolContext {

    /** toolContext 映射中承载本上下文的键 */
    public static final String KEY = "memoryCtx";

    private final Long userId;

    /** 任务入队时的记忆纪元，写入前复核 */
    private final Integer memoryEpoch;

    /** 笔记更新：本次读到的最后一条可分析消息，写入新笔记时整理位置前移到它；dream 为 null */
    private final Long noteCoveredTo;

    /** 本次调用使用的文字模型，写入深记忆时记到记录上 */
    private Long modelId;

    /** 模型当前掌握的笔记版本，null=它读到的是"没有笔记" */
    private Integer noteVersion;

    /** 模型当前掌握的深记忆版本，null=它读到的是"没有深记忆" */
    private Integer deepVersion;

    /** 长度骤减复核只做一次：触发过之后同一次 dream 不再比较长度 */
    private boolean shrinkReviewed;

    /** 模型是否提交过记忆笔记（不论那次有没有写入） */
    private boolean noteWriteAttempted;

    private boolean noteWritten;

    /** 模型是否提交过深记忆（不论那次有没有写入） */
    private boolean deepWriteAttempted;

    private boolean deepWritten;

    /** 工具出现过非预期异常（如存储不可用）：即使模型正常收尾，本次任务也按失败处理 */
    private boolean toolFailed;

    public MemoryToolContext(Long userId, Integer memoryEpoch, Long noteCoveredTo) {
        this.userId = userId;
        this.memoryEpoch = memoryEpoch;
        this.noteCoveredTo = noteCoveredTo;
    }

    /** 取上下文；缺失或没有账户身份直接拒绝执行（防无身份调用） */
    public static MemoryToolContext from(ToolContext toolContext) {
        Object value = toolContext == null ? null : toolContext.getContext().get(KEY);
        if (!(value instanceof MemoryToolContext ctx) || ctx.userId == null) {
            throw new IllegalStateException("记忆工具执行上下文缺失");
        }
        return ctx;
    }

    public Long getUserId() {
        return userId;
    }

    public Integer getMemoryEpoch() {
        return memoryEpoch;
    }

    public Long getNoteCoveredTo() {
        return noteCoveredTo;
    }

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long modelId) {
        this.modelId = modelId;
    }

    public Integer getNoteVersion() {
        return noteVersion;
    }

    public void setNoteVersion(Integer noteVersion) {
        this.noteVersion = noteVersion;
    }

    public Integer getDeepVersion() {
        return deepVersion;
    }

    public void setDeepVersion(Integer deepVersion) {
        this.deepVersion = deepVersion;
    }

    public boolean isShrinkReviewed() {
        return shrinkReviewed;
    }

    public void markShrinkReviewed() {
        this.shrinkReviewed = true;
    }

    public boolean isNoteWritten() {
        return noteWritten;
    }

    public void markNoteWritten() {
        this.noteWritten = true;
    }

    public boolean isNoteWriteAttempted() {
        return noteWriteAttempted;
    }

    public void markNoteWriteAttempted() {
        this.noteWriteAttempted = true;
    }

    public boolean isDeepWritten() {
        return deepWritten;
    }

    public void markDeepWritten() {
        this.deepWritten = true;
    }

    public boolean isDeepWriteAttempted() {
        return deepWriteAttempted;
    }

    public void markDeepWriteAttempted() {
        this.deepWriteAttempted = true;
    }

    public boolean isToolFailed() {
        return toolFailed;
    }

    public void markToolFailed() {
        this.toolFailed = true;
    }

    public void clearToolFailed() {
        this.toolFailed = false;
    }
}
