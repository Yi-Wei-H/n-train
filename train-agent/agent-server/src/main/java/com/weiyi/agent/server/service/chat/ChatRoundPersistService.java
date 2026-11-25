package com.weiyi.agent.server.service.chat;

import com.weiyi.agent.server.constant.AgentConstants;
import com.weiyi.agent.server.req.AMessageReq;
import com.weiyi.agent.server.service.conversation.AConversationService;
import com.weiyi.agent.server.service.conversation.AMessageService;
import com.weiyi.agent.server.service.memory.MemoryDocumentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 聊天轮次事务落库：整轮消息 + 会话聚合 + 记忆任务 Outbox 在同一本地事务提交（消息不丢任务也不丢）。
 * 每轮消息在这里写下记忆标记——以用户发送这一轮时的记忆开关状态为准，关闭期间的轮次任何记忆任务都读不到。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatRoundPersistService {

    private final AMessageService messageService;
    private final AConversationService conversationService;
    private final MemoryDocumentService documentService;

    /**
     * 落一轮正常消息并维护记忆触发条件，返回本轮消息 id。
     * userContent 为展示原文，userContentMasked 为喂模型净化版（空=回退原文）；
     * reply 为空=失败轮（用户输入保留）；usageLogId 可空（无模型调用的固定回复轮）。
     *
     * @param memoryAllowed    用户发送这一轮时记忆是否开启：照此写记忆标记，开启才计入笔记更新的轮数
     * @param forceNoteUpdate  本轮是"忘掉X / 禁止X"指令：额外触发一次笔记更新（不再计入轮数）
     */
    @Transactional(rollbackFor = Exception.class)
    public Long saveRoundWithTasks(Long conversationId, Long userId, Long cardId, String userContent,
                                   String userContentMasked, String reply, Long modelId, Long usageLogId,
                                   boolean memoryAllowed, boolean forceNoteUpdate) {
        Long messageId = messageService.create(round(conversationId, cardId, userContent, userContentMasked,
                reply, modelId, usageLogId, memoryAllowed));
        conversationService.incrementMessageCount(conversationId);
        if (memoryAllowed) {
            if (forceNoteUpdate) {
                documentService.triggerForgetUpdate(userId, conversationId, messageId);
            } else {
                documentService.countAnalyzableRound(userId, conversationId, messageId);
            }
        }
        return messageId;
    }

    /**
     * 只落消息与轮数聚合，不入队任何异步任务，也不进入记忆（标记写不允许、不计入轮数）：错误轮专用——
     * 固定错误文案不是模型产出，不应被整理进记忆。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long saveRoundOnly(Long conversationId, Long userId, Long cardId, String userContent,
                              String userContentMasked, String reply, Long modelId, Long usageLogId) {
        Long messageId = messageService.create(round(conversationId, cardId, userContent, userContentMasked,
                reply, modelId, usageLogId, false));
        conversationService.incrementMessageCount(conversationId);
        return messageId;
    }

    private AMessageReq round(Long conversationId, Long cardId, String userContent, String userContentMasked,
                              String reply, Long modelId, Long usageLogId, boolean memoryAllowed) {
        AMessageReq req = new AMessageReq();
        req.setConversationId(conversationId);
        req.setRole(AgentConstants.MESSAGE_ROLE_USER);
        req.setUserContent(userContent);
        req.setUserContentMasked(userContentMasked);
        req.setCardId(cardId);
        req.setReply(reply);
        req.setChatModelId(modelId);
        req.setUsageLogId(usageLogId);
        req.setMemoryAllowed(memoryAllowed);
        return req;
    }
}
