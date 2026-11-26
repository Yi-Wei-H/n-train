package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.dto.ADreamCandidateDTO;
import com.weiyi.agent.server.entity.AMessage;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 会话消息 mapper：常规读写走 MP，记忆任务的消息读取与 dream 候选查询写在 resources/mapper/AMessageMapper.xml。 */
public interface AMessageMapper extends BaseMapper<AMessage> {

    /**
     * 记忆任务的源数据读取：某账户名下 id 大于 afterId 且允许记忆的消息，按 id 升序（跨会话）。
     * 消息表没有 user_id，经会话表定位账户；已逻辑删除的会话不参与。
     * 按“账户 → 会话 → 消息”逐个会话用索引读取，读取量只和该账户自己的会话数、位置之后的消息数有关。
     */
    List<AMessage> selectMemoryAllowed(@Param("userId") Long userId, @Param("afterId") long afterId,
                                       @Param("limit") int limit);

    /**
     * dream 扫描的候选账户：dream 位置以后可分析的用户轮达到 minRounds，且上次 dream 成功时间不早于
     * 当前时间往前 intervalHours 小时（从没 dream 过的不限）。没有深记忆记录的账户按位置 0 计；
     * 没有设置行的账户按开启计、纪元取 0。同时带出最新一条可分析用户轮的消息 id 与所在会话。
     */
    List<ADreamCandidateDTO> selectDreamCandidates(@Param("minRounds") int minRounds,
                                                   @Param("intervalHours") int intervalHours);

    /** 某账户最新一条消息的 id（记忆清空时把整理位置移到当前），没有消息返回 null；逐个会话取最大值 */
    Long selectLatestIdByUser(@Param("userId") Long userId);
}
