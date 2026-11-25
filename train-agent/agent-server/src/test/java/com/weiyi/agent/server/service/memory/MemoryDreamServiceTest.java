package com.weiyi.agent.server.service.memory;

import com.weiyi.agent.server.ai.tool.MemoryToolContext;
import com.weiyi.agent.server.entity.AMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** dream 的纯逻辑部分：分批读取的游标推进与批数上限、各批提炼结果的合并、重构阶段收尾后的写入检查 */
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
    @DisplayName("合并提炼结果：只有一批时原样交给重构阶段；空白的批次跳过")
    void mergeDistillates() {
        assertEquals("只有一批", MemoryDreamService.mergeDistillates(List.of("只有一批")));
        assertEquals("", MemoryDreamService.mergeDistillates(List.of()));
        assertEquals("## 第 1 批\n甲\n\n## 第 3 批\n乙",
                MemoryDreamService.mergeDistillates(List.of(" 甲 ", "  ", "乙\n")));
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
        return MemoryDreamService.distillInBatches(from, batchRounds, maxBatches,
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
