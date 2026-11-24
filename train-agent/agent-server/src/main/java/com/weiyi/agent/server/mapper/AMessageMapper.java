package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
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

    /** 某账户最新一条消息的 id（记忆清空时把整理位置移到当前），没有消息返回 null */
    @Select("""
            SELECT MAX(m.id) FROM a_message m
            JOIN a_conversation c ON c.id = m.conversation_id
             WHERE c.user_id = #{userId} AND c.deleted = 0
            """)
    Long selectLatestIdByUser(@Param("userId") Long userId);
}
