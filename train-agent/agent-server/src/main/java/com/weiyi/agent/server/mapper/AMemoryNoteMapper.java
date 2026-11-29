package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.dto.AMemoryDocOverviewDTO;
import com.weiyi.agent.server.entity.AMemoryNote;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 记忆笔记 mapper：常规读写走 MP，条件写入与复位的 SQL 写在 resources/mapper/AMemoryNoteMapper.xml。 */
public interface AMemoryNoteMapper extends BaseMapper<AMemoryNote> {

    /** 可分析轮数 +1，没有记录则建记录；已逻辑删除的记录不复活（影响行数为 0） */
    int increasePendingRounds(@Param("userId") Long userId);

    /** 可分析轮数清零（笔记更新任务入队后调用） */
    int resetPendingRounds(@Param("userId") Long userId);

    /**
     * 新建笔记记录：已有记录（含已逻辑删除的）则什么都不写，返回 0。
     * coveredId 可空，新建时的整理位置。
     */
    int insertIfAbsent(@Param("userId") Long userId, @Param("content") String content,
                       @Param("coveredId") Long coveredId);

    /**
     * 按乐观锁版本覆写：版本与调用方读到的一致才更新，返回 0 表示期间被修改、没有写入。
     * coveredId 为空时不动整理位置（dream 与用户编辑只改正文）。
     */
    int updateByVersion(@Param("userId") Long userId, @Param("content") String content,
                        @Param("expectedVersion") Integer expectedVersion, @Param("coveredId") Long coveredId);

    /** 清空记忆后的复位：正文置空、整理位置移到 coveredId、轮数清零；没有记录则建记录 */
    int resetForClear(@Param("userId") Long userId, @Param("coveredId") Long coveredId);

    /** 管理端列表批量概览：按用户 ID 取更新时间与是否有内容，不回传正文；已逻辑删除的不返回 */
    List<AMemoryDocOverviewDTO> selectOverviewByUserIds(@Param("userIds") List<Long> userIds);
}
