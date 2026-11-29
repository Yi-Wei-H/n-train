package com.weiyi.agent.server.service.memory;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.weiyi.agent.api.dto.AUserMemoryOverviewDTO;
import com.weiyi.agent.server.dto.AMemoryDocOverviewDTO;
import com.weiyi.agent.server.entity.AUserMemorySetting;
import com.weiyi.agent.server.mapper.AMemoryNoteMapper;
import com.weiyi.agent.server.mapper.AUserMemoryDeepMapper;
import com.weiyi.agent.server.mapper.AUserMemorySettingMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 管理端批量记忆概览：三表各查一次按 userId 合并；三表都没有记录的用户不出现在结果里 */
class MemoryServiceTest {

    private AUserMemorySettingMapper settingMapper;
    private AUserMemoryDeepMapper deepMapper;
    private AMemoryNoteMapper noteMapper;
    private MemoryService service;

    /** wrapper 的 lambda 列名解析需要 TableInfo 缓存，单测无 MP 启动流程须手动注册 */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AUserMemorySetting.class);
    }

    @BeforeEach
    void setUp() {
        settingMapper = mock(AUserMemorySettingMapper.class);
        deepMapper = mock(AUserMemoryDeepMapper.class);
        noteMapper = mock(AMemoryNoteMapper.class);
        service = new MemoryService(settingMapper, deepMapper, noteMapper);
    }

    @Test
    @DisplayName("入参为空直接返回空 Map，不查库")
    void overviewOfEmptyInput() {
        assertTrue(service.overviewOf(List.of()).isEmpty());
        assertTrue(service.overviewOf(null).isEmpty());
    }

    @Test
    @DisplayName("三表按 userId 合并：开关与版本来自设置行，两份文档各带更新时间与是否有内容；三表都没有记录的用户不出现")
    void overviewOfMergesByUser() {
        when(settingMapper.selectList(any())).thenReturn(List.of(setting(7L, 1, 5), setting(8L, 2, 3)));
        when(deepMapper.selectOverviewByUserIds(any())).thenReturn(List.of(doc(7L, "2026-01-01T10:00:00", true)));
        when(noteMapper.selectOverviewByUserIds(any())).thenReturn(List.of(
                doc(7L, "2026-01-02T10:00:00", true),
                doc(8L, "2026-01-03T10:00:00", false),
                doc(9L, "2026-01-04T10:00:00", true)));

        Map<Long, AUserMemoryOverviewDTO> overview = service.overviewOf(List.of(7L, 8L, 9L, 10L));

        assertEquals(3, overview.size());
        AUserMemoryOverviewDTO u7 = overview.get(7L);
        assertEquals(1, u7.getEnabled());
        assertEquals(5, u7.getVersion());
        assertEquals(LocalDateTime.parse("2026-01-02T10:00:00"), u7.getNoteUpdatedAt());
        assertTrue(u7.getNoteHasContent());
        assertEquals(LocalDateTime.parse("2026-01-01T10:00:00"), u7.getDeepUpdatedAt());
        assertTrue(u7.getDeepHasContent());
        // 9 号只有笔记没有设置行：更新时间与内容状态照常带出，开关留空交给调用方按默认开启处理
        AUserMemoryOverviewDTO u9 = overview.get(9L);
        assertNull(u9.getEnabled());
        assertNull(u9.getDeepUpdatedAt());
        assertNull(u9.getDeepHasContent());
        assertEquals(LocalDateTime.parse("2026-01-04T10:00:00"), u9.getNoteUpdatedAt());
        assertTrue(u9.getNoteHasContent());
        // 10 号三表都没有记录：不出现
        assertFalse(overview.containsKey(10L));
        // 8 号：笔记有记录但正文为空（清空后的状态）→ 有更新时间、无内容；没有深记忆
        assertNull(overview.get(8L).getDeepUpdatedAt());
        assertNull(overview.get(8L).getDeepHasContent());
        assertEquals(2, overview.get(8L).getEnabled());
        assertEquals(LocalDateTime.parse("2026-01-03T10:00:00"), overview.get(8L).getNoteUpdatedAt());
        assertFalse(overview.get(8L).getNoteHasContent());
    }

    private AUserMemorySetting setting(long userId, int enabled, int version) {
        AUserMemorySetting row = new AUserMemorySetting();
        row.setUserId(userId);
        row.setEnabled(enabled);
        row.setVersion(version);
        row.setMemoryEpoch(0);
        return row;
    }

    private AMemoryDocOverviewDTO doc(long userId, String updatedAt, boolean hasContent) {
        AMemoryDocOverviewDTO row = new AMemoryDocOverviewDTO();
        row.setUserId(userId);
        row.setUpdatedAt(LocalDateTime.parse(updatedAt));
        row.setHasContent(hasContent);
        return row;
    }
}
