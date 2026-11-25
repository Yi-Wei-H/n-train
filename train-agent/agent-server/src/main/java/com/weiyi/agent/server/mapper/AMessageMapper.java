package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.dto.ADreamCandidateDTO;
import com.weiyi.agent.server.entity.AMessage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface AMessageMapper extends BaseMapper<AMessage> {

    /**
     * 记忆任务的源数据读取：某账户名下 id 大于 afterId 且允许记忆的消息，按 id 升序（跨会话）。
     * 消息表没有 user_id，经会话表定位账户；已逻辑删除的会话不参与。
     */
    @Select("""
            SELECT m.* FROM a_message m
            JOIN a_conversation c ON c.id = m.conversation_id
             WHERE c.user_id = #{userId} AND c.deleted = 0
               AND m.memory_allowed = 1 AND m.id > #{afterId}
             ORDER BY m.id
             LIMIT #{limit}
            """)
    List<AMessage> selectMemoryAllowed(@Param("userId") Long userId, @Param("afterId") long afterId,
                                       @Param("limit") int limit);

    /**
     * dream 扫描的候选账户：dream 位置以后可分析的用户轮达到 minRounds，且上次 dream 成功时间不早于
     * 当前时间往前 intervalHours 小时（从没 dream 过的不限）。没有深记忆记录的账户按位置 0 计；
     * 没有设置行的账户按开启计、纪元取 0。同时带出最新一条可分析用户轮的消息 id 与所在会话。
     */
    @Select("""
            SELECT c.user_id,
                   COUNT(*)                                             AS new_rounds,
                   MAX(m.id)                                            AS last_message_id,
                   (ARRAY_AGG(m.conversation_id ORDER BY m.id DESC))[1] AS conversation_id,
                   COALESCE(s.memory_epoch, 0)                          AS memory_epoch
              FROM a_message m
              JOIN a_conversation c ON c.id = m.conversation_id
              LEFT JOIN a_user_memory_deep d ON d.user_id = c.user_id
              LEFT JOIN a_user_memory_setting s ON s.user_id = c.user_id
             WHERE c.deleted = 0
               AND m.role = 'user' AND m.memory_allowed = 1
               AND m.id > COALESCE(d.dream_covered_id, 0)
               AND (s.enabled IS NULL OR s.enabled = 1)
               AND (d.last_dream_at IS NULL
                    OR d.last_dream_at <= now() - #{intervalHours} * INTERVAL '1 hour')
             GROUP BY c.user_id, s.memory_epoch
            HAVING COUNT(*) >= #{minRounds}
             ORDER BY MAX(m.id)
            """)
    List<ADreamCandidateDTO> selectDreamCandidates(@Param("minRounds") int minRounds,
                                                   @Param("intervalHours") int intervalHours);

    /** 某账户最新一条消息的 id（记忆清空时把整理位置移到当前），没有消息返回 null */
    @Select("""
            SELECT MAX(m.id) FROM a_message m
            JOIN a_conversation c ON c.id = m.conversation_id
             WHERE c.user_id = #{userId} AND c.deleted = 0
            """)
    Long selectLatestIdByUser(@Param("userId") Long userId);
}
