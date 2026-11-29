package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.dto.AMemoryDocOverviewDTO;
import com.weiyi.agent.server.entity.AUserMemoryDeep;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 深记忆 mapper：常规读取走 MP，条件写入与 dream 收尾的 SQL 写在 resources/mapper/AUserMemoryDeepMapper.xml。 */
public interface AUserMemoryDeepMapper extends BaseMapper<AUserMemoryDeep> {

    /**
     * 新建深记忆记录：已有记录则什么都不写，返回 0。
     * modelId 可空，写入这份深记忆的记忆 AI 模型。
     */
    int insertIfAbsent(@Param("userId") Long userId, @Param("content") String content,
                       @Param("modelId") Long modelId);

    /**
     * 按乐观锁版本覆写：版本与调用方读到的一致才更新，返回 0 表示期间被修改、没有写入。
     * modelId 为空时不动"最近写入的记忆 AI 模型"（用户手动编辑）。
     */
    int updateByVersion(@Param("userId") Long userId, @Param("content") String content,
                        @Param("expectedVersion") Integer expectedVersion, @Param("modelId") Long modelId);

    /** dream 收尾：整理位置移到 coveredId 并记录成功时间；没有记录则建记录 */
    int markDreamDone(@Param("userId") Long userId, @Param("coveredId") Long coveredId);

    /** 清空记忆后的复位：正文置空、整理位置移到 coveredId；没有记录则建记录 */
    int resetForClear(@Param("userId") Long userId, @Param("coveredId") Long coveredId);

    /** 管理端列表批量概览：按用户 ID 取更新时间与是否有内容，不回传正文；没有记录的用户不返回 */
    List<AMemoryDocOverviewDTO> selectOverviewByUserIds(@Param("userIds") List<Long> userIds);
}
