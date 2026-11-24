package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.entity.AMemoryNote;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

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
