package com.weiyi.agent.server.ai.tool;

import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.common.redis.service.RedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 引用存储语义：车票类整批覆盖（文档体积不随轮次增长）、内容相同复用引用、
 * 未涉及的种类原样保留；单条写入按内容去重。
 */
class ToolRefManagerTest {

    private static final long CONV = 9001L;
    private static final long USER = 7001L;

    private Map<String, String> redis;
    private ToolRefManager refManager;

    @BeforeEach
    void setUp() {
        redis = new HashMap<>();
        RedisService redisService = mock(RedisService.class);
        when(redisService.get(anyString(), eq(String.class)))
                .thenAnswer(inv -> redis.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            redis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(redisService).set(anyString(), any(), any(Duration.class));
        refManager = new ToolRefManager(redisService, new AgentProperties());
    }

    private static Map<String, Object> ticket(String trainCode) {
        return Map.of("trainCode", trainCode, "fromStation", "VNP", "toStation", "SHH",
                "fromName", "北京南", "toName", "上海虹桥", "rideDate", "2026-12-10");
    }

    @Test
    @DisplayName("第二次查询整批覆盖：旧车票引用失效，文档不膨胀")
    void replaceBatchDropsStaleTickets() {
        ToolRefManager.RefBatch first = refManager.batch(CONV, USER);
        String g1 = first.put("TICKET", ticket("G1"));
        String g2 = first.put("TICKET", ticket("G2"));
        first.put("LIST", Map.of("rideDate", "2026-12-10"));
        assertEquals(0, first.commit(), "首次无旧条目可丢弃");

        ToolRefManager.RefBatch second = refManager.batch(CONV, USER);
        String d1 = second.put("TICKET", ticket("D1"));
        second.put("LIST", Map.of("rideDate", "2026-12-11"));
        int dropped = second.commit();

        assertEquals(3, dropped, "上一批 2 张车票 + 1 个 listToken 全部失效");
        assertEquals(null, refManager.resolve(CONV, USER, g1, "TICKET"), "旧车票引用已失效");
        assertEquals(null, refManager.resolve(CONV, USER, g2, "TICKET"));
        assertNotNull(refManager.resolve(CONV, USER, d1, "TICKET"), "新引用有效");
        assertEquals(2, docSize(), "文档体积等于最近一次查询规模");
    }

    @Test
    @DisplayName("相同内容复用原引用：重查同区间不会换 ref")
    void samePayloadReusesRef() {
        ToolRefManager.RefBatch first = refManager.batch(CONV, USER);
        String ref = first.put("TICKET", ticket("G1"));
        first.commit();

        ToolRefManager.RefBatch second = refManager.batch(CONV, USER);
        assertEquals(ref, second.put("TICKET", ticket("G1")));
        assertEquals(0, second.commit(), "全部复用则无丢弃");
        assertEquals(1, docSize());
    }

    @Test
    @DisplayName("未涉及的种类原样保留：查车票不动乘车人引用")
    void untouchedKindSurvives() {
        String passengerRef = refManager.save(CONV, USER, "PASSENGER", Map.of("passengerId", 55L));

        ToolRefManager.RefBatch batch = refManager.batch(CONV, USER);
        batch.put("TICKET", ticket("G1"));
        int dropped = batch.commit();

        assertEquals(0, dropped);
        assertNotNull(refManager.resolve(CONV, USER, passengerRef, "PASSENGER"));
        assertEquals(2, docSize());
    }

    @Test
    @DisplayName("批内重复 put 相同内容：同一个 ref，条目不为空")
    void duplicatePutInBatch() {
        ToolRefManager.RefBatch batch = refManager.batch(CONV, USER);
        String a = batch.put("TICKET", ticket("G1"));
        String b = batch.put("TICKET", ticket("G1"));
        batch.commit();

        assertEquals(a, b);
        assertNotNull(refManager.resolve(CONV, USER, a, "TICKET"));
        assertEquals(1, docSize());
    }

    @Test
    @DisplayName("单条写入按内容去重：乘车人反复查询不新增引用")
    void saveDeduplicates() {
        String a = refManager.save(CONV, USER, "PASSENGER", Map.of("passengerId", 55L));
        String b = refManager.save(CONV, USER, "PASSENGER", Map.of("passengerId", 55L));
        String c = refManager.save(CONV, USER, "PASSENGER", Map.of("passengerId", 66L));

        assertEquals(a, b, "同一乘车人复用原引用");
        assertNotEquals(a, c);
        assertEquals(2, docSize());
    }

    @Test
    @DisplayName("引用不跨用户复用")
    void refIsBoundToUser() {
        ToolRefManager.RefBatch batch = refManager.batch(CONV, USER);
        String ref = batch.put("TICKET", ticket("G1"));
        batch.commit();

        assertEquals(null, refManager.resolve(CONV, 8888L, ref, "TICKET"));
        assertEquals(null, refManager.resolve(CONV, USER, ref, "LIST"), "种类不符同样拒绝");
    }

    /** 读回文档条目数：JSON 反序列化确认真的写进了 Redis 而不是只在内存 */
    private int docSize() {
        String json = redis.values().stream().findFirst().orElse(null);
        if (json == null) {
            return 0;
        }
        return com.weiyi.common.core.util.JacksonUtil.fromJson(json,
                new tools.jackson.core.type.TypeReference<java.util.LinkedHashMap<String, Object>>() {
                }).size();
    }
}
