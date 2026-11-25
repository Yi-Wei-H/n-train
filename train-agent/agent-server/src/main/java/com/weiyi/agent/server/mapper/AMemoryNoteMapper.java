package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.entity.AMemoryNote;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface AMemoryNoteMapper extends BaseMapper<AMemoryNote> {

    /** 可分析轮数 +1，没有记录则建记录；已逻辑删除的记录不复活（影响行数为 0） */
    @Insert("""
            INSERT INTO a_memory_note (user_id, pending_rounds, version, deleted, created_at, updated_at)
            VALUES (#{userId}, 1, 0, 0, now(), now())
            ON CONFLICT (user_id) DO UPDATE
                SET pending_rounds = a_memory_note.pending_rounds + 1, updated_at = now()
             WHERE a_memory_note.deleted = 0
            """)
    int increasePendingRounds(@Param("userId") Long userId);

    /** 可分析轮数清零（笔记更新任务入队后调用） */
    @Update("""
            UPDATE a_memory_note
               SET pending_rounds = 0, updated_at = now()
             WHERE user_id = #{userId} AND deleted = 0
            """)
    int resetPendingRounds(@Param("userId") Long userId);

    /**
     * 新建笔记记录：已有记录（含已逻辑删除的）则什么都不写，返回 0。
     * coveredId 可空，新建时的整理位置。
     */
    @Insert("""
            INSERT INTO a_memory_note (user_id, content, note_covered_id, pending_rounds, version, deleted,
                                       created_at, updated_at)
            VALUES (#{userId}, #{content}, #{coveredId,jdbcType=BIGINT}, 0, 0, 0, now(), now())
            ON CONFLICT (user_id) DO NOTHING
            """)
    int insertIfAbsent(@Param("userId") Long userId, @Param("content") String content,
                       @Param("coveredId") Long coveredId);

    /**
     * 按乐观锁版本覆写：版本与调用方读到的一致才更新，返回 0 表示期间被修改、没有写入。
     * coveredId 为空时不动整理位置（dream 与用户编辑只改正文）。
     */
    @Update("""
            UPDATE a_memory_note
               SET content = #{content},
                   note_covered_id = COALESCE(#{coveredId,jdbcType=BIGINT}, note_covered_id),
                   version = version + 1,
                   updated_at = now()
             WHERE user_id = #{userId} AND deleted = 0 AND version = #{expectedVersion}
            """)
    int updateByVersion(@Param("userId") Long userId, @Param("content") String content,
                        @Param("expectedVersion") Integer expectedVersion, @Param("coveredId") Long coveredId);

    /** 清空记忆后的复位：正文置空、整理位置移到 coveredId、轮数清零；没有记录则建记录 */
    @Insert("""
            INSERT INTO a_memory_note (user_id, content, note_covered_id, pending_rounds, version, deleted,
                                       created_at, updated_at)
            VALUES (#{userId}, '', #{coveredId}, 0, 0, 0, now(), now())
            ON CONFLICT (user_id) DO UPDATE
                SET content = '', note_covered_id = EXCLUDED.note_covered_id, pending_rounds = 0,
                    version = a_memory_note.version + 1, updated_at = now()
             WHERE a_memory_note.deleted = 0
            """)
    int resetForClear(@Param("userId") Long userId, @Param("coveredId") Long coveredId);
}
