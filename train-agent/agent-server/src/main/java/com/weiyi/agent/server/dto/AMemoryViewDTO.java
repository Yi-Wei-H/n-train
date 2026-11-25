package com.weiyi.agent.server.dto;

import com.weiyi.agent.server.entity.AUserMemorySetting;
import lombok.Data;

/** 记忆管理页视图：深记忆、记忆笔记各一个编辑框，加总开关 */
@Data
public class AMemoryViewDTO {

    private AMemoryDocDTO deep;

    private AMemoryDocDTO note;

    private AUserMemorySetting setting;
}
