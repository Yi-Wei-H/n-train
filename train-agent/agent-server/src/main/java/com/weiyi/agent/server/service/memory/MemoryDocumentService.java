package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.api.dto.AUserMemoryDocDTO;
import com.weiyi.agent.api.dto.AUserMemoryViewDTO;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.dto.AMemoryDocDTO;
import com.weiyi.agent.server.dto.AMemoryViewDTO;
import com.weiyi.agent.server.entity.AMemoryNote;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import com.weiyi.agent.server.mapper.AMemoryNoteMapper;
import com.weiyi.agent.server.mapper.AMessageMapper;
import com.weiyi.agent.server.mapper.AUserMemoryDeepMapper;
import com.weiyi.agent.server.req.AMemoryDocReq;
import com.weiyi.common.core.exception.BusinessException;
import com.weiyi.common.core.exception.ErrorCode;
import com.weiyi.common.core.util.BizAssert;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 记忆文档（深记忆、记忆笔记）的读取与写入。每账户各一篇 md，整篇一次更新，不存在写了一半的文档。
 * 记忆 AI 写入与用户手动编辑共用同一套边界：内容安全校验、长度上限、乐观锁版本（只能基于读到的哪一版写）；
 * 记忆任务写入还要复核纪元。校验不过或调用异常时旧文档原样保留。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryDocumentService {

    /** “记住X”追加一行时，与并发改写笔记的记忆任务撞版本的最多重试次数 */
    private static final int APPEND_MAX_ATTEMPTS = 3;

    private final AMemoryNoteMapper noteMapper;
    private final AUserMemoryDeepMapper deepMapper;
    private final AMessageMapper messageMapper;
    private final MemoryTaskOutboxService outboxService;
    private final MemoryService memoryService;
    private final MemoryCommandValidator validator;
    private final AgentProperties agentProperties;

    // ---------------- 读取 ----------------

    /** 记忆笔记，没有记录返回 null */
    public AMemoryNote noteOf(Long userId) {
        return noteMapper.selectById(userId);
    }

    /** 深记忆，没有记录返回 null */
    public AUserMemoryDeep deepOf(Long userId) {
        return deepMapper.selectById(userId);
    }

    /** 文档正文；没有内容一律回"无"（提示词模板约定无内容写"无"） */
    public static String textOrNone(String content) {
        return content == null || content.isBlank() ? "无" : content;
    }

    /** 每轮注入对话的两份文档全文 */
    public record Documents(String deep, String note) {
    }

    /** 注入对话用的两份文档：记忆关闭时不读文档，都回"无"——关闭那刻起对话模型只拿到对话上下文 */
    public Documents documentsForPrompt(Long userId) {
        if (!memoryService.enabled(userId)) {
            return new Documents("无", "无");
        }
        return documentsOf(userId);
    }

    /** 不看开关，直接读两份文档（用户主动查看时使用） */
    public Documents documentsOf(Long userId) {
        AUserMemoryDeep deep = deepOf(userId);
        AMemoryNote note = noteOf(userId);
        return new Documents(textOrNone(deep == null ? null : deep.getContent()),
                textOrNone(note == null ? null : note.getContent()));
    }

    /** 管理页视图：深记忆、记忆笔记与开关状态；没有记录的文档按空内容、版本 0 展示 */
    public AMemoryViewDTO view(Long userId) {
        AUserMemoryDeep deep = deepOf(userId);
        AMemoryNote note = noteOf(userId);
        AMemoryViewDTO view = new AMemoryViewDTO();
        view.setDeep(deep == null
                ? emptyDoc(agentProperties.getMemory().getDeepMaxLength())
                : toDoc(deep.getContent(), deep.getVersion(), deep.getUpdatedAt(),
                        agentProperties.getMemory().getDeepMaxLength(), deep.getLastDreamAt()));
        view.setNote(note == null
                ? emptyDoc(agentProperties.getMemory().getNoteMaxLength())
                : toDoc(note.getContent(), note.getVersion(), note.getUpdatedAt(),
                        agentProperties.getMemory().getNoteMaxLength(), null));
        view.setSetting(memoryService.settingOf(userId));
        return view;
    }

    /**
     * 管理端视图：与用户侧 view 同源（deepOf/noteOf），但只回展示需要的字段，
     * 开关状态只回布尔——管理员对记忆只读，不暴露版本、纪元等内部值。
     * phone/nickname 不在这里填：记忆表只有 userId，由 admin 侧调 member 服务补全。
     */
    public AUserMemoryViewDTO adminView(Long userId) {
        AUserMemoryDeep deep = deepOf(userId);
        AMemoryNote note = noteOf(userId);
        AUserMemoryViewDTO view = new AUserMemoryViewDTO();
        view.setUserId(userId);
        view.setDeep(deep == null
                ? emptyAdminDoc()
                : adminDoc(deep.getContent(), deep.getUpdatedAt(), deep.getLastDreamAt()));
        view.setNote(note == null
                ? emptyAdminDoc()
                : adminDoc(note.getContent(), note.getUpdatedAt(), null));
        view.setEnabled(memoryService.enabled(userId));
        return view;
    }

    // ---------------- 用户直接编辑 ----------------

    /**
     * 用户直接编辑深记忆（整篇 md）；版本与读到的版本不一致提示刷新。
     * 返回的版本可以直接用于下一次编辑：覆写是原版本 +1，新建的记录版本就是 0。
     */
    @Transactional(rollbackFor = Exception.class)
    public AMemoryDocDTO updateDeep(Long userId, AMemoryDocReq req) {
        int max = agentProperties.getMemory().getDeepMaxLength();
        String text = normalizeDocument(req.getContent(), max, "深记忆");
        BizAssert.isTrue(req.getVersion() != null, ErrorCode.PARAM_ERROR, "版本不能为空");
        if (deepMapper.updateByVersion(userId, text, req.getVersion(), null) > 0) {
            return toDoc(text, req.getVersion() + 1, LocalDateTime.now(), max, null);
        }
        // 还没有记录且客户端看到的也是版本 0：新建；已有记录则上面已按版本比对，这里建不出来即冲突
        boolean created = req.getVersion() == 0 && deepMapper.insertIfAbsent(userId, text, null) > 0;
        BizAssert.isTrue(created, ErrorCode.DATA_CONFLICT, "深记忆已变更，请刷新后重试");
        return toDoc(text, 0, LocalDateTime.now(), max, null);
    }

    /** 用户直接编辑记忆笔记（整篇 md）；版本与读到的版本不一致提示刷新。返回的版本口径同 updateDeep */
    @Transactional(rollbackFor = Exception.class)
    public AMemoryDocDTO updateNote(Long userId, AMemoryDocReq req) {
        int max = agentProperties.getMemory().getNoteMaxLength();
        String text = normalizeDocument(req.getContent(), max, "记忆笔记");
        BizAssert.isTrue(req.getVersion() != null, ErrorCode.PARAM_ERROR, "版本不能为空");
        if (noteMapper.updateByVersion(userId, text, req.getVersion(), null) > 0) {
            return toDoc(text, req.getVersion() + 1, LocalDateTime.now(), max, null);
        }
        boolean created = req.getVersion() == 0 && noteMapper.insertIfAbsent(userId, text, null) > 0;
        BizAssert.isTrue(created, ErrorCode.DATA_CONFLICT, "记忆笔记已变更，请刷新后重试");
        return toDoc(text, 0, LocalDateTime.now(), max, null);
    }

    /**
     * “记住X”：在记忆笔记末尾追加一行（由调用方组好：已确认、记录时间、依据为用户明确要求）。
     * 追加后超过笔记上限则不写入返回 false；与记忆任务撞版本时重读重试。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean appendNote(Long userId, String line) {
        int max = agentProperties.getMemory().getNoteMaxLength();
        for (int attempt = 0; attempt < APPEND_MAX_ATTEMPTS; attempt++) {
            AMemoryNote note = noteMapper.selectById(userId);
            if (note == null) {
                if (noteMapper.insertIfAbsent(userId, line, null) > 0) {
                    return true;
                }
                continue; // 并发建了记录：重读后走追加
            }
            String current = note.getContent();
            String merged = current == null || current.isBlank() ? line : current + "\n" + line;
            if (merged.length() > max) {
                return false;
            }
            if (noteMapper.updateByVersion(userId, merged, note.getVersion(), null) > 0) {
                return true;
            }
        }
        throw new BusinessException(ErrorCode.DATA_CONFLICT, "记忆笔记正在被整理，请稍后再试");
    }

    /** 清空记忆：两份文档置空、两个整理位置移到当前最新消息，并递增纪元作废在途任务；此前的消息不再进入记忆 */
    @Transactional(rollbackFor = Exception.class)
    public void clear(Long userId) {
        Long latestId = messageMapper.selectLatestIdByUser(userId);
        long coveredTo = latestId == null ? 0L : latestId;
        noteMapper.resetForClear(userId, coveredTo);
        deepMapper.resetForClear(userId, coveredTo);
        memoryService.bumpEpoch(userId);
        log.info("[memory] 记忆已清空：userId={}, 整理位置移到 {}", userId, coveredTo);
    }

    /**
     * 清空深记忆：仅深记忆置空、dream 整理位置移到当前最新消息并递增纪元作废在途任务；记忆笔记不受影响。
     * 此前深记忆位置之后的消息不会再次进入 dream。
     */
    @Transactional(rollbackFor = Exception.class)
    public void clearDeep(Long userId) {
        deepMapper.resetForClear(userId, latestCoveredTo(userId));
        memoryService.bumpEpoch(userId);
        log.info("[memory] 深记忆已清空：userId={}", userId);
    }

    /** 清空记忆笔记：仅笔记置空、笔记整理位置移到当前最新消息并递增纪元作废在途任务；深记忆不受影响 */
    @Transactional(rollbackFor = Exception.class)
    public void clearNote(Long userId) {
        noteMapper.resetForClear(userId, latestCoveredTo(userId));
        memoryService.bumpEpoch(userId);
        log.info("[memory] 记忆笔记已清空：userId={}", userId);
    }

    // ---------------- 笔记更新的触发 ----------------

    /**
     * 一条可分析的用户轮落库后调用（与落库同事务）：可分析轮数 +1，达到更新轮数则入队一次笔记更新并把轮数清零。
     * 轮数只在入队时清零——任务失败时未整理的轮次仍在笔记位置之后，下次触发会一并读到。
     */
    @Transactional(rollbackFor = Exception.class)
    public void countAnalyzableRound(Long userId, Long conversationId, Long messageId) {
        if (noteMapper.increasePendingRounds(userId) == 0) {
            return; // 笔记记录已随注销清理，不再累计
        }
        AMemoryNote note = noteMapper.selectById(userId);
        if (note != null && note.getPendingRounds() >= agentProperties.getMemory().getNoteUpdateThresholdRounds()) {
            noteMapper.resetPendingRounds(userId);
            enqueue(userId, conversationId, messageId, AgentConstants.MEMORY_TASK_NOTE_UPDATE);
        }
    }

    /** 用户说“忘掉X”：额外触发一次笔记更新，把用户原话带给记忆 AI（与那一轮落库同事务） */
    public void triggerForgetUpdate(Long userId, Long conversationId, Long messageId) {
        enqueue(userId, conversationId, messageId, AgentConstants.MEMORY_TASK_NOTE_FORGET);
    }

    // ---------------- 记忆任务写入 ----------------

    /**
     * 记忆任务覆写记忆笔记（一条语句）：正文整篇替换；coveredTo 非空时同时把笔记整理位置前移到它。
     * 写入前复核任务纪元——用户在模型调用期间关闭或清空记忆，这次写入不得落地。
     *
     * @param expectedVersion 任务读到的那一版，没读到过记录传 null；与库中不一致即冲突
     * @param coveredTo       笔记更新传入本次读到的最后一条可分析消息；dream 只改正文，传 null
     */
    @Transactional(rollbackFor = Exception.class)
    public MemoryWriteResult saveNoteByTask(Long userId, String content, Integer memoryEpoch,
                                            Integer expectedVersion, Long coveredTo) {
        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            return MemoryWriteResult.TASK_INVALID;
        }
        int updated = expectedVersion == null
                ? noteMapper.insertIfAbsent(userId, content, coveredTo)
                : noteMapper.updateByVersion(userId, content, expectedVersion, coveredTo);
        return updated > 0 ? MemoryWriteResult.OK : MemoryWriteResult.VERSION_CONFLICT;
    }

    // ---------------- dream 写入与收尾 ----------------

    /**
     * dream 覆写深记忆（一条语句）：正文整篇替换，dream 整理位置不动（收尾时单独前移）。
     * 写入前复核任务纪元——用户在模型调用期间关闭或清空记忆，这次写入不得落地。
     *
     * @param expectedVersion 记忆 AI 读到的那一版，没读到过记录传 null；与库中不一致即冲突
     * @param modelId         写入这份深记忆的记忆 AI 模型
     */
    @Transactional(rollbackFor = Exception.class)
    public MemoryWriteResult saveDeepByTask(Long userId, String content, Integer memoryEpoch,
                                            Integer expectedVersion, Long modelId) {
        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            return MemoryWriteResult.TASK_INVALID;
        }
        int updated = expectedVersion == null
                ? deepMapper.insertIfAbsent(userId, content, modelId)
                : deepMapper.updateByVersion(userId, content, expectedVersion, modelId);
        return updated > 0 ? MemoryWriteResult.OK : MemoryWriteResult.VERSION_CONFLICT;
    }

    /**
     * dream 收尾：dream 整理位置前移到 coveredTo，并记下成功时间；没有深记忆记录则建记录。
     * 纪元不一致（dream 期间用户关闭或清空了记忆）则什么都不动——关闭期间两个位置都不前移。返回是否生效。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean finishDream(Long userId, Long coveredTo, Integer memoryEpoch) {
        if (!memoryService.taskAlive(userId, memoryEpoch)) {
            return false;
        }
        deepMapper.markDreamDone(userId, coveredTo);
        return true;
    }

    // ---------------- 内部 ----------------

    private void enqueue(Long userId, Long conversationId, Long messageId, String taskType) {
        Integer memoryEpoch = memoryService.settingOf(userId).getMemoryEpoch();
        outboxService.enqueue(userId, conversationId, messageId, taskType, memoryEpoch);
    }

    /** 用户提交的整篇文档：允许为空（即清空该文档）；非空时做长度与内容安全校验 */
    private String normalizeDocument(String content, int maxLength, String docName) {
        BizAssert.isTrue(content == null || content.length() <= maxLength, ErrorCode.AI_INPUT_INVALID,
                docName + "超过长度上限（" + maxLength + " 字符）");
        if (content != null && !content.isBlank()) {
            validator.validateSafety(content);
        }
        return content == null ? "" : content;
    }

    private AMemoryDocDTO emptyDoc(int maxLength) {
        return toDoc("", 0, null, maxLength, null);
    }

    private AMemoryDocDTO toDoc(String content, Integer version, LocalDateTime updatedAt,
                                int maxLength, LocalDateTime lastDreamAt) {
        AMemoryDocDTO doc = new AMemoryDocDTO();
        doc.setContent(content == null ? "" : content);
        doc.setVersion(version);
        doc.setMaxLength(maxLength);
        doc.setUpdatedAt(updatedAt);
        doc.setLastDreamAt(lastDreamAt);
        return doc;
    }

    /** 当前最新消息 id 作为清空后的整理位置（此前的消息不再进入记忆）；一条消息都没有则为 0 */
    private long latestCoveredTo(Long userId) {
        Long latestId = messageMapper.selectLatestIdByUser(userId);
        return latestId == null ? 0L : latestId;
    }

    private AUserMemoryDocDTO adminDoc(String content, LocalDateTime updatedAt, LocalDateTime lastDreamAt) {
        AUserMemoryDocDTO doc = new AUserMemoryDocDTO();
        doc.setContent(content == null ? "" : content);
        doc.setUpdatedAt(updatedAt);
        doc.setLastDreamAt(lastDreamAt);
        return doc;
    }

    private AUserMemoryDocDTO emptyAdminDoc() {
        return adminDoc(null, null, null);
    }
}
