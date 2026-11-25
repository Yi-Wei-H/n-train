package com.weiyi.agent.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.weiyi.agent.server.entity.AUserChatState;
import org.apache.ibatis.annotations.Param;

/** 账户会话指针 mapper：常规读写走 MP，并发建行与行锁读取写在 resources/mapper/AUserChatStateMapper.xml。 */
public interface AUserChatStateMapper extends BaseMapper<AUserChatState> {

    /** 并发首聊安全建行：冲突忽略（不中断事务），随后 selectForUpdate 等锁重读 */
    int insertIgnore(@Param("userId") Long userId);

    /** 指针行锁：发送链路在同一事务内串行化首建/翻篇/占用判定 */
    AUserChatState selectForUpdate(@Param("userId") Long userId);
}
