package com.weiyi.agent.server.service.memory;

import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * 同一账户的记忆任务串行执行。笔记更新与 dream 分属两个主题，MQ 自身不保证跨主题串行，
 * 这里用账户级锁把同账户的任务排成一队：后来的任务等前一个结束再执行。
 * 锁带自动过期，持锁实例崩溃不会死锁；等锁超时抛出，交 MQ 重投。
 */
@Component
@RequiredArgsConstructor
public class MemoryTaskLock {

    /** 等待同账户前一个任务的最长时间：dream 分批提炼可能持续数分钟 */
    private static final long WAIT_MILLIS = 300_000L;

    /** 持锁上限，超过即自动释放 */
    private static final long LEASE_MILLIS = 900_000L;

    private final RedisService redisService;

    /** 在账户锁内执行任务；任务抛出的异常原样上抛，锁在 finally 释放 */
    public <T> T runLocked(Long userId, Supplier<T> task) {
        String lock = RedisKeys.memoryTaskLock(userId);
        if (!redisService.tryLock(lock, WAIT_MILLIS, LEASE_MILLIS)) {
            throw new IllegalStateException("同一账户的记忆任务长时间未结束，本次放弃执行等待重投：userId=" + userId);
        }
        try {
            return task.get();
        } finally {
            redisService.unlock(lock);
        }
    }
}
