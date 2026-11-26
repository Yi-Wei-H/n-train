package com.weiyi.agent.server.ai.tool;

import tools.jackson.core.type.TypeReference;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.common.core.util.JacksonUtil;
import com.weiyi.common.redis.constant.RedisKeys;
import com.weiyi.common.redis.service.RedisService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 工具短期引用管理：listToken/ticketRef/passengerRef/orderRef/itemRef → 真实业务对象。
 * 引用值不可猜测且不含可反解的业务数据；绑定 userId + conversationId，
 * 与工作记忆同 TTL（键过期引用即整体失效），防止模型构造他人 id 或跨会话引用。
 * 存储为整文档 JSON 字符串，读改写整存整取（同账户串行前提下无并发冲突）。
 */
@Component
@RequiredArgsConstructor
public class ToolRefManager {

    private static final TypeReference<LinkedHashMap<String, RefEntry>> DOC_TYPE =
            new TypeReference<>() {
            };

    private final RedisService redisService;
    private final AgentProperties agentProperties;

    /**
     * 单条写入，无覆盖语义：用于分页结果——多页引用需并存，整批覆盖会互相踢掉。
     * 内容相同则复用已有引用，同一业务对象反复查询不会重复签发。
     */
    public String save(Long conversationId, Long userId, String kind, Map<String, Object> payload) {
        String key = RedisKeys.agentToolRef(conversationId);
        LinkedHashMap<String, RefEntry> doc = loadDoc(conversationId);
        String existing = findRef(doc, userId, kind, payload);
        if (existing != null) {
            // 复用同样回写，维持滑动 TTL
            redisService.set(key, JacksonUtil.toJson(doc), ttl());
            return existing;
        }
        String ref = randomRef();
        doc.put(ref, newEntry(userId, kind, payload));
        redisService.set(key, JacksonUtil.toJson(doc), ttl());
        return ref;
    }

    /** 开启一次整批覆盖写入：put 若干条后 commit，全程一次读、一次写 */
    public RefBatch batch(Long conversationId, Long userId) {
        return new RefBatch(conversationId, userId, loadDoc(conversationId));
    }

    /** 解析引用：不存在 / 种类不符 / 归属不符均返回 null（不区分原因，不泄露目标是否存在） */
    public Map<String, Object> resolve(Long conversationId, Long userId, String ref, String expectedKind) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        RefEntry entry = loadDoc(conversationId).get(ref.trim());
        if (entry == null || !expectedKind.equals(entry.getKind()) || !userId.equals(entry.getUserId())) {
            return null;
        }
        return entry.getPayload();
    }

    /** 在同一集合中查找内容相同、归属同一用户的引用（数字按 long 归一，规避 JSON 反序列化的 Integer/Long 差异） */
    private static String findRef(Map<String, RefEntry> doc, Long userId, String kind, Map<String, Object> payload) {
        for (Map.Entry<String, RefEntry> e : doc.entrySet()) {
            RefEntry entry = e.getValue();
            if (userId.equals(entry.getUserId()) && kind.equals(entry.getKind())
                    && samePayload(payload, entry.getPayload())) {
                return e.getKey();
            }
        }
        return null;
    }

    private static boolean samePayload(Map<String, Object> a, Map<String, Object> b) {
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (Map.Entry<String, Object> e : a.entrySet()) {
            if (!b.containsKey(e.getKey()) || !sameValue(e.getValue(), b.get(e.getKey()))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameValue(Object x, Object y) {
        if (x == null || y == null) {
            return x == y;
        }
        if (x instanceof Number nx && y instanceof Number ny) {
            return nx.longValue() == ny.longValue();
        }
        return x.equals(y);
    }

    private static RefEntry newEntry(Long userId, String kind, Map<String, Object> payload) {
        RefEntry entry = new RefEntry();
        entry.setKind(kind);
        entry.setUserId(userId);
        entry.setPayload(payload);
        return entry;
    }

    private LinkedHashMap<String, RefEntry> loadDoc(Long conversationId) {
        String json = redisService.get(RedisKeys.agentToolRef(conversationId), String.class);
        if (json == null || json.isEmpty()) {
            return new LinkedHashMap<>();
        }
        return JacksonUtil.fromJson(json, DOC_TYPE);
    }

    private static String randomRef() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private Duration ttl() {
        return Duration.ofMinutes(agentProperties.getMemory().getWorkTtlMinutes());
    }

    @Data
    public static class RefEntry {
        private String kind;
        private Long userId;
        private Map<String, Object> payload;
    }

    /**
     * 整批覆盖写入器：本次 put 过的种类视为"整批替换"，未 put 的种类原样保留。
     * 先删后存合并为一次写入——真按 DEL 再 SET，写失败会让全部引用凭空消失。
     */
    public final class RefBatch {

        private final Long conversationId;
        private final Long userId;
        private final LinkedHashMap<String, RefEntry> existing;
        /** 本次产出（复用旧 ref + 新签发 ref），最终覆盖进入文档 */
        private final LinkedHashMap<String, RefEntry> next = new LinkedHashMap<>();
        private final Set<String> touchedKinds = new HashSet<>();
        private boolean committed;

        private RefBatch(Long conversationId, Long userId, LinkedHashMap<String, RefEntry> existing) {
            this.conversationId = conversationId;
            this.userId = userId;
            this.existing = existing;
        }

        /** 签发一条引用：内容相同则复用（先查本批，再查旧文档） */
        public String put(String kind, Map<String, Object> payload) {
            if (committed) {
                throw new IllegalStateException("RefBatch 已提交，不能继续 put");
            }
            touchedKinds.add(kind);
            String reused = findRef(next, userId, kind, payload);
            if (reused == null) {
                reused = findRef(existing, userId, kind, payload);
            }
            if (reused != null) {
                // 命中本批已签发条目时原样保留；命中旧文档时才搬进本批
                if (!next.containsKey(reused)) {
                    next.put(reused, existing.get(reused));
                }
                return reused;
            }
            String ref = randomRef();
            next.put(ref, newEntry(userId, kind, payload));
            return ref;
        }

        /**
         * 提交：涉及种类的旧条目整体丢弃，未涉及种类原样保留，连同本批条目一次写回。
         *
         * @return 被视为失效而丢弃的旧条目数，用于观测文档是否真被压平
         */
        public int commit() {
            if (committed) {
                throw new IllegalStateException("RefBatch 只能提交一次");
            }
            committed = true;
            if (touchedKinds.isEmpty()) {
                return 0;
            }
            LinkedHashMap<String, RefEntry> doc = new LinkedHashMap<>();
            for (Map.Entry<String, RefEntry> e : existing.entrySet()) {
                if (!touchedKinds.contains(e.getValue().getKind())) {
                    doc.put(e.getKey(), e.getValue());
                }
            }
            // 被丢弃的旧条目 = (原有总数 - 未涉及种类保留数) - 本批复用数
            int dropped = existing.size() - doc.size() - countReused();
            doc.putAll(next);
            redisService.set(RedisKeys.agentToolRef(conversationId), JacksonUtil.toJson(doc), ttl());
            return Math.max(dropped, 0);
        }

        private int countReused() {
            int reused = 0;
            for (String ref : next.keySet()) {
                if (existing.containsKey(ref)) {
                    reused++;
                }
            }
            return reused;
        }
    }
}
