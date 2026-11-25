package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface AUserMemoryDeepMapper extends BaseMapper<AUserMemoryDeep> {

    /**
     * 新建深记忆记录：已有记录则什么都不写，返回 0。
     * modelId 可空，写入这份深记忆的记忆 AI 模型。
     */
    @Insert("""
            INSERT INTO a_user_memory_deep (user_id, content, dream_model_id, version, created_at, updated_at)
            VALUES (#{userId}, #{content}, #{modelId,jdbcType=BIGINT}, 0, now(), now())
            ON CONFLICT (user_id) DO NOTHING
            """)
    int insertIfAbsent(@Param("userId") Long userId, @Param("content") String content,
                       @Param("modelId") Long modelId);

    /**
     * 按乐观锁版本覆写：版本与调用方读到的一致才更新，返回 0 表示期间被修改、没有写入。
     * modelId 为空时不动"最近写入的记忆 AI 模型"（用户手动编辑）。
     */
    @Update("""
            UPDATE a_user_memory_deep
               SET content = #{content},
                   dream_model_id = COALESCE(#{modelId,jdbcType=BIGINT}, dream_model_id),
                   version = version + 1,
                   updated_at = now()
             WHERE user_id = #{userId} AND version = #{expectedVersion}
            """)
    int updateByVersion(@Param("userId") Long userId, @Param("content") String content,
                        @Param("expectedVersion") Integer expectedVersion, @Param("modelId") Long modelId);

    /** dream 收尾：整理位置移到 coveredId 并记录成功时间；没有记录则建记录 */
    @Insert("""
            INSERT INTO a_user_memory_deep (user_id, dream_covered_id, last_dream_at, version, created_at, updated_at)
            VALUES (#{userId}, #{coveredId}, now(), 0, now(), now())
            ON CONFLICT (user_id) DO UPDATE
                SET dream_covered_id = EXCLUDED.dream_covered_id, last_dream_at = now(), updated_at = now()
            """)
    int markDreamDone(@Param("userId") Long userId, @Param("coveredId") Long coveredId);

    /** 清空记忆后的复位：正文置空、整理位置移到 coveredId；没有记录则建记录 */
    @Insert("""
            INSERT INTO a_user_memory_deep (user_id, content, dream_covered_id, version, created_at, updated_at)
            VALUES (#{userId}, '', #{coveredId}, 0, now(), now())
            ON CONFLICT (user_id) DO UPDATE
                SET content = '', dream_covered_id = EXCLUDED.dream_covered_id,
                    version = a_user_memory_deep.version + 1, updated_at = now()
            """)
    int resetForClear(@Param("userId") Long userId, @Param("coveredId") Long coveredId);
}
