package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.entity.AMemoryNote;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import com.weiyi.agent.server.mapper.AMemoryNoteMapper;
import com.weiyi.agent.server.mapper.AUserMemoryDeepMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 记忆文档（记忆笔记、深记忆）的读取与写入。每账户各一篇 md，整篇一次更新，不存在写了一半的文档。
 * 写入一律带乐观锁版本：调用方传"它读到的那一版"，期间被别人改过就返回冲突而不是覆盖；
 * 校验不过或调用异常时旧文档原样保留。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryDocumentService {

    private final AMemoryNoteMapper noteMapper;
    private final AUserMemoryDeepMapper deepMapper;
    private final MemoryService memoryService;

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
}
