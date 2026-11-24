package com.weiyi.agent.server.service.memory;

/**
 * 记忆任务写入文档的结果。服务端不解析文档内容，写入是否生效只取决于边界条件：
 * 乐观锁版本、任务纪元；文档长度与内容检查在工具层完成。
 */
public enum MemoryWriteResult {

    /** 已写入 */
    OK,

    /** 文档在本次任务期间被别的操作修改（版本不一致），需要调用方重新读取后再提交 */
    VERSION_CONFLICT,

    /** 任务已作废：记忆被关闭或清空（开关关闭、纪元不一致），不得再写入 */
    TASK_INVALID
}
