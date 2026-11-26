package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.tool.MemoryToolContext;
import com.weiyi.agent.server.entity.AMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** dream 的纯逻辑部分：分批读取的游标推进与批数上限、各批并行提炼后按批序合并、调用重试、重构阶段收尾后的写入检查 */
class MemoryDreamServiceTest {

    /** 按游标读的内存数据源：返回 id 大于 cursor 的前 limit 条 */
    private final List<AMessage> store = new ArrayList<>();
    private final List<Long> readCursors = new ArrayList<>();
    private final List<String> batchInfos = new ArrayList<>();

    @Test
    @DisplayName("分批读取：不足一批就读完，只读一次，整理位置是最后一条")
    void singleBatch() {
        seed(5);

        MemoryDreamService.DistillResult result = distill(0L, 10, 5);

        assertEquals(List.of(0L), readCursors);
        assertEquals(5L, result.coveredTo());
        assertEquals(1, result.batches());
        assertFalse(result.truncated());
        assertEquals("提炼-5条", result.text());
        assertEquals(List.of("本次新增对话不多，一批读完。"), batchInfos);
    }

    @Test
    @DisplayName("分批读取：游标逐批前移，最后一批不足一批即停，各批结果带批次标题合并")
    void cursorAdvancesPerBatch() {
        seed(250);

        MemoryDreamService.DistillResult result = distill(30L, 100, 5);

        assertEquals(List.of(30L, 130L, 230L), readCursors);
        assertEquals(250L, result.coveredTo());
        assertEquals(3, result.batches());
        assertFalse(result.truncated());
        assertEquals("## 第 1 批\n提炼-100条\n\n## 第 2 批\n提炼-100条\n\n## 第 3 批\n提炼-20条", result.text());
        assertTrue(batchInfos.get(0).contains("这是第 1 批"), "多批时批次说明要告诉记忆 AI 后面还有别的批次");
        assertTrue(batchInfos.get(0).contains("各批结果会合并后再整理"));
    }

    @Test
    @DisplayName("分批读取：达到单次批数上限就停，整理位置只走到读到的地方，没读的留给下次")
    void stopsAtBatchLimit() {
        seed(1000);

        MemoryDreamService.DistillResult result = distill(0L, 100, 5);

        assertEquals(5, readCursors.size());
        assertEquals(500L, result.coveredTo());
        assertEquals(5, result.batches());
        assertTrue(result.truncated());
    }

    @Test
    @DisplayName("分批读取：从已有整理位置之后读；位置之后没有可分析消息则没有产物")
    void readsAfterPosition() {
        seed(1000);

        MemoryDreamService.DistillResult result = distill(1000L, 100, 5);

        assertNull(result.coveredTo());
        assertEquals(0, result.batches());
        assertEquals("", result.text());
    }

    @Test
    @DisplayName("分批读取：每批条数不是正数直接报错，否则一次也读不到、dream 静默不执行")
    void invalidBatchRounds() {
        assertThrows(IllegalArgumentException.class, () -> distill(0L, 0, 5));
    }

    @Test
    @DisplayName("启动校验：每批读取条数为空或不大于 0 直接失败，不让 dream 静默不执行")
    void batchRoundsCheckedOnStartup() {
        assertDoesNotThrow(() -> MemoryDreamService.checkBatchRounds(200));
        assertThrows(IllegalStateException.class, () -> MemoryDreamService.checkBatchRounds(0));
        assertThrows(IllegalStateException.class, () -> MemoryDreamService.checkBatchRounds(null));
    }

    @Test
    @DisplayName("并行提炼：各批在不同线程执行，完成顺序与批次顺序不同也按批序合并")
    void parallelBatchesKeepOrder() {
        seed(300);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        Set<String> threadNames = ConcurrentHashMap.newKeySet();
        try {
            MemoryDreamService.DistillResult result = MemoryDreamService.distillInBatches(0L, 100, 5, pool,
                    (cursor, limit) -> store.stream().filter(message -> message.getId() > cursor).limit(limit).toList(),
                    (batch, batchInfo) -> {
                        threadNames.add(Thread.currentThread().getName());
                        // 第 1 批最慢：完成顺序是 3、2、1，合并仍要按批次编号
                        long batchNo = (batch.get(0).getId() - 1) / 100;
                        try {
                            Thread.sleep(300 - batchNo * 100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return "批" + (batchNo + 1);
                    });

            assertEquals(3, result.batches());
            assertEquals(300L, result.coveredTo());
            assertEquals("## 第 1 批\n批1\n\n## 第 2 批\n批2\n\n## 第 3 批\n批3", result.text());
            assertTrue(threadNames.size() >= 2, "各批的提炼应在线程池里并行执行");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("启动校验：调用重试次数为空或负数直接失败，0 是合法值（不重试）")
    void callRetriesCheckedOnStartup() {
        assertDoesNotThrow(() -> MemoryDreamService.checkCallRetries(0));
        assertDoesNotThrow(() -> MemoryDreamService.checkCallRetries(1));
        assertThrows(IllegalStateException.class, () -> MemoryDreamService.checkCallRetries(-1));
        assertThrows(IllegalStateException.class, () -> MemoryDreamService.checkCallRetries(null));
    }

    @Test
    @DisplayName("调用重试：失败重试指定次数后成功；全部失败返回 null 且不抛出")
    void retryBehavior() {
        AtomicInteger calls = new AtomicInteger();
        String ok = MemoryDreamService.withRetry(1, "提炼", 7L, () -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("boom");
            }
            return "ok";
        });
        assertEquals("ok", ok);
        assertEquals(2, calls.get());

        calls.set(0);
        Integer failed = MemoryDreamService.withRetry(1, "重构", 7L, () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("boom");
        });
        assertNull(failed);
        assertEquals(2, calls.get(), "重试 1 次 = 首次 + 重试共 2 次调用");

        calls.set(0);
        MemoryDreamService.withRetry(0, "提炼", 7L, () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("boom");
        });
        assertEquals(1, calls.get(), "重试 0 次只调用一次");
    }

    @Test
    @DisplayName("合并提炼结果：只有一批时原样交给重构阶段；空白的批次跳过")
    void mergeDistillates() {
        assertEquals("只有一批", MemoryDreamService.mergeDistillates(List.of("只有一批")));
        assertEquals("", MemoryDreamService.mergeDistillates(List.of()));
        assertEquals("## 第 1 批\n甲\n\n## 第 3 批\n乙",
                MemoryDreamService.mergeDistillates(List.of(" 甲 ", "  ", "乙\n")));
    }

    @Test
    @DisplayName("失败批次以占位文本参与合并：批次编号保留，其余批次照常")
    void failedBatchPlaceholderMerges() {
        String merged = MemoryDreamService.mergeDistillates(List.of("甲", MemoryDreamService.BATCH_FAILED_TEXT));
        assertEquals("## 第 1 批\n甲\n\n## 第 2 批\n" + MemoryDreamService.BATCH_FAILED_TEXT, merged);
    }

    @Test
    @DisplayName("收尾检查：没有提交或已写入成功都算正常；提交过却没写入、工具出错未恢复则整次按失败")
    void writesSettled() {
        MemoryToolContext untouched = new MemoryToolContext(7L, 3, null);
        assertDoesNotThrow(() -> MemoryDreamService.assertWritesSettled(untouched), "不需要改文档不是失败");

        MemoryToolContext deepOnly = new MemoryToolContext(7L, 3, null);
        deepOnly.markDeepWriteAttempted();
        deepOnly.markDeepWritten();
        assertDoesNotThrow(() -> MemoryDreamService.assertWritesSettled(deepOnly));

        MemoryToolContext noteOnly = new MemoryToolContext(7L, 3, null);
        noteOnly.markNoteWriteAttempted();
        assertDoesNotThrow(() -> MemoryDreamService.assertWritesSettled(noteOnly), "只提交过记忆笔记、深记忆没动不算失败");

        MemoryToolContext deepUnwritten = new MemoryToolContext(7L, 3, null);
        deepUnwritten.markDeepWriteAttempted();
        assertThrows(IllegalStateException.class, () -> MemoryDreamService.assertWritesSettled(deepUnwritten));

        MemoryToolContext noteFailed = new MemoryToolContext(7L, 3, null);
        noteFailed.markToolFailed();
        assertThrows(IllegalStateException.class, () -> MemoryDreamService.assertWritesSettled(noteFailed));
    }

    private void seed(int count) {
        for (long id = 1; id <= count; id++) {
            AMessage message = new AMessage();
            message.setId(id);
            store.add(message);
        }
    }

    private MemoryDreamService.DistillResult distill(long from, int batchRounds, int maxBatches) {
        return MemoryDreamService.distillInBatches(from, batchRounds, maxBatches, Runnable::run,
                (cursor, limit) -> {
                    readCursors.add(cursor);
                    return store.stream().filter(message -> message.getId() > cursor).limit(limit).toList();
                },
                (batch, batchInfo) -> {
                    batchInfos.add(batchInfo);
                    return "提炼-" + batch.size() + "条";
                });
    }
}
