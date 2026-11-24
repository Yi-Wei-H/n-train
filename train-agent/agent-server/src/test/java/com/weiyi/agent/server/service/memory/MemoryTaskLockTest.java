package com.weiyi.agent.server.service.memory;

import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 同一账户的记忆任务串行：拿到锁才执行，无论成败都释放；等不到锁抛出交 MQ 重投 */
class MemoryTaskLockTest {

    private RedisService redisService;
    private MemoryTaskLock lock;

    @BeforeEach
    void setUp() {
        redisService = mock(RedisService.class);
        lock = new MemoryTaskLock(redisService);
    }

    @Test
    @DisplayName("拿到锁：执行任务并释放")
    void runsAndUnlocks() {
        when(redisService.tryLock(anyString(), anyLong(), anyLong())).thenReturn(true);

        assertEquals("done", lock.runLocked(7L, () -> "done"));
        verify(redisService).unlock(RedisKeys.memoryTaskLock(7L));
    }

    @Test
    @DisplayName("任务抛异常：异常原样上抛，锁仍然释放")
    void unlocksOnFailure() {
        when(redisService.tryLock(anyString(), anyLong(), anyLong())).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> lock.runLocked(7L, () -> {
            throw new IllegalStateException("boom");
        }));
        verify(redisService).unlock(RedisKeys.memoryTaskLock(7L));
    }

    @Test
    @DisplayName("等不到锁：抛出交 MQ 重投，不执行任务也不释放别人的锁")
    void lockTimeoutPropagates() {
        when(redisService.tryLock(anyString(), anyLong(), anyLong())).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> lock.runLocked(7L, () -> "done"));
        verify(redisService, never()).unlock(anyString());
    }
}
