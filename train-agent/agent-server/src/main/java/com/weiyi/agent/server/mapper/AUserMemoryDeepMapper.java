package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface AUserMemoryDeepMapper extends BaseMapper<AUserMemoryDeep> {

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
