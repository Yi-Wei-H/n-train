-- =====================================================================
-- ntrain_agent 建表脚本（PostgreSQL 14+，需先启用 pgvector 扩展）
--
-- 说明：知识库向量数据不建表 —— 由 Spring AI PgVectorStore 自建自管
-- =====================================================================

DROP DATABASE IF EXISTS ntrain_agent;
CREATE DATABASE ntrain_agent
    WITH ENCODING = 'UTF8'
         LC_COLLATE = 'C'
         LC_CTYPE = 'C'
         TEMPLATE = template0;

-- ---------------------------------------------------------------------
-- 模型预设表：预置常见厂商的接入模板（baseURL + 上游格式 + 认证方式），管理员据此一键接入
-- （初始数据见 02_init_data.sql；仅作创建 a_model 时的模板，创建后快照，改预设不影响已建配置）
-- ---------------------------------------------------------------------
CREATE TABLE a_model_preset (
    id             BIGINT       NOT NULL,
    vendor         VARCHAR(32)  NOT NULL,
    preset_name    VARCHAR(64)  NOT NULL,
    model_type     SMALLINT     NOT NULL,
    base_url       VARCHAR(255) NOT NULL,
    api_format     SMALLINT     NOT NULL DEFAULT 1,
    auth_type      SMALLINT     NOT NULL DEFAULT 1,
    auth_key_name  VARCHAR(64)  NULL,
    api_model_id   VARCHAR(64)  NOT NULL,
    default_params VARCHAR(512) NULL,
    description    VARCHAR(255) NULL,
    sort_no        INT          NOT NULL DEFAULT 0,
    status         SMALLINT     NOT NULL DEFAULT 1,
    deleted        SMALLINT     NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_preset_vendor_model ON a_model_preset (vendor, api_model_id);

COMMENT ON TABLE a_model_preset IS '模型预设表';
COMMENT ON COLUMN a_model_preset.vendor IS '厂商标识：deepseek等';
COMMENT ON COLUMN a_model_preset.preset_name IS '展示名，如 DeepSeek-Chat';
COMMENT ON COLUMN a_model_preset.model_type IS '模型类型：1文字;2向量';
COMMENT ON COLUMN a_model_preset.base_url IS '上游 API 地址';
COMMENT ON COLUMN a_model_preset.api_format IS '上游格式：1 OpenAI兼容-chat 2 OpenAI兼容-Responses 3 Anthropic(messages) 4 Gemini(generateContent)';
COMMENT ON COLUMN a_model_preset.auth_type IS '认证方式：1 Bearer头 2 Key头直传 3 查询参数';
COMMENT ON COLUMN a_model_preset.auth_key_name IS '认证字段名';
COMMENT ON COLUMN a_model_preset.api_model_id IS '厂商侧模型 ID';
COMMENT ON COLUMN a_model_preset.default_params IS '默认参数快照：temperature/max_tokens 等';
COMMENT ON COLUMN a_model_preset.sort_no IS '展示排序，小在前';
COMMENT ON COLUMN a_model_preset.status IS '1上架 2下架';

-- ---------------------------------------------------------------------
-- 模型配置表：运行时生效的模型实例（从预设创建或自建，API KEY AES 加密存储）
-- ---------------------------------------------------------------------
CREATE TABLE a_model (
    id            BIGINT       NOT NULL,
    model_name    VARCHAR(64)  NOT NULL,
    model_type    SMALLINT     NOT NULL,
    provider      VARCHAR(32)  NOT NULL,
    base_url      VARCHAR(255) NOT NULL,
    api_format    SMALLINT     NOT NULL DEFAULT 1,
    auth_type     SMALLINT     NOT NULL DEFAULT 1,
    auth_key_name VARCHAR(64)  NULL,
    api_model_id  VARCHAR(64)  NOT NULL,
    api_key       VARCHAR(512) NOT NULL,
    preset_id     BIGINT       NULL,
    params        VARCHAR(512) NULL,
    status        SMALLINT     NOT NULL DEFAULT 1,
    remark        VARCHAR(255) NULL,
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE INDEX idx_model_type_status ON a_model (model_type, status);

COMMENT ON TABLE a_model IS '模型配置表';
COMMENT ON COLUMN a_model.model_name IS '展示名';
COMMENT ON COLUMN a_model.model_type IS '模型类型：1文字 2向量';
COMMENT ON COLUMN a_model.provider IS '厂商标识';
COMMENT ON COLUMN a_model.base_url IS '上游 API 地址';
COMMENT ON COLUMN a_model.api_format IS '上游格式：1 OpenAI兼容-chat 2 OpenAI兼容-Responses 3 Anthropic(messages) 4 Gemini(generateContent)';
COMMENT ON COLUMN a_model.auth_type IS '认证方式：1 Bearer头 2 Key头直传 3 查询参数';
COMMENT ON COLUMN a_model.auth_key_name IS '认证字段名';
COMMENT ON COLUMN a_model.api_model_id IS '厂商侧模型 ID';
COMMENT ON COLUMN a_model.api_key IS 'API KEY';
COMMENT ON COLUMN a_model.preset_id IS '来源预设 ID';
COMMENT ON COLUMN a_model.params IS '默认参数';
COMMENT ON COLUMN a_model.status IS '1启用 2停用';

-- ---------------------------------------------------------------------
-- 用户模型表：用户对各模型的使用权与每日配额（实时频率限制走 Redis 滑窗）
-- ---------------------------------------------------------------------
CREATE TABLE a_user_model (
    id          BIGINT      NOT NULL,
    user_id     BIGINT      NOT NULL,
    model_id    BIGINT      ,
    status      SMALLINT    NOT NULL DEFAULT 1,
    daily_quota INT         NOT NULL DEFAULT 0,
    deleted     SMALLINT    NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_user_model ON a_user_model (user_id, model_id);

COMMENT ON TABLE a_user_model IS '用户模型表';
COMMENT ON COLUMN a_user_model.status IS '状态：1可用 2禁用';
COMMENT ON COLUMN a_user_model.daily_quota IS '每日调用上限(次数)：0=不限';

-- ---------------------------------------------------------------------
-- 知识库表：上传文档的元数据（向量化数据在 Spring AI 的 vector_store 表）
-- ---------------------------------------------------------------------
CREATE TABLE a_kb (
    id          BIGINT       NOT NULL,
    kb_name     VARCHAR(128) NOT NULL,
    file_name   VARCHAR(255) NOT NULL,
    file_type   VARCHAR(16)  NULL,
    file_size   BIGINT       NULL,
    chunk_count INT          NOT NULL DEFAULT 0,
    status      SMALLINT     NOT NULL DEFAULT 1,
    fail_reason VARCHAR(512) NULL,
    creator_id  BIGINT       NOT NULL,
    deleted     SMALLINT     NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE INDEX idx_kb_status ON a_kb (status);

COMMENT ON TABLE a_kb IS '知识库表';
COMMENT ON COLUMN a_kb.kb_name IS '知识库名称';
COMMENT ON COLUMN a_kb.file_type IS '文件类型：pdf/md/txt/docx';
COMMENT ON COLUMN a_kb.file_size IS '文件大小(字节)';
COMMENT ON COLUMN a_kb.chunk_count IS '切片数量';
COMMENT ON COLUMN a_kb.status IS '状态：1处理中 2可用 3失败';
COMMENT ON COLUMN a_kb.fail_reason IS '失败原因';
COMMENT ON COLUMN a_kb.creator_id IS '上传管理员ID';

-- ---------------------------------------------------------------------
-- 会话表：用户会话元信息（消息在 a_message）
-- ---------------------------------------------------------------------
CREATE TABLE a_conversation (
    id                 BIGINT       NOT NULL,
    user_id            BIGINT       NOT NULL,
    title              VARCHAR(128) NOT NULL DEFAULT '新会话',
    chat_model_id      BIGINT       NULL,
    message_count      INT          NOT NULL DEFAULT 0,
    last_message_at    TIMESTAMPTZ  NULL,
    last_interaction_at TIMESTAMPTZ NULL,
    title_status       SMALLINT     NOT NULL DEFAULT 0,
    title_triggered_at TIMESTAMPTZ  NULL,
    status             SMALLINT     NOT NULL DEFAULT 1,
    deleted            SMALLINT     NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE INDEX idx_conv_user_time ON a_conversation (user_id, last_message_at);

COMMENT ON TABLE a_conversation IS '会话表';
COMMENT ON COLUMN a_conversation.chat_model_id IS '文字模型ID';
COMMENT ON COLUMN a_conversation.message_count IS '消息数';
COMMENT ON COLUMN a_conversation.last_message_at IS '最近消息时间';
COMMENT ON COLUMN a_conversation.last_interaction_at IS '最近有效用户交互时间（72h翻篇判定锚点；标题/系统任务不刷新）';
COMMENT ON COLUMN a_conversation.title_status IS '标题状态：0未触发 1生成中 2成功 3最终失败（保留占位不补发）';
COMMENT ON COLUMN a_conversation.title_triggered_at IS '标题任务首次触发时间（每会话只触发一次）';
COMMENT ON COLUMN a_conversation.status IS '状态：1正常 2归档';

-- ---------------------------------------------------------------------
-- 账户当前会话指针表：一账户一行，指向唯一当前主会话（从未交流为空）。
-- active_request_id 为主回复占用位：同账户同时只允许一个主回复任务，
-- 流结束/失败 CAS 释放；实例崩溃由占用超时（active_since + 阈值）兜底回收。
-- ---------------------------------------------------------------------
CREATE TABLE a_user_chat_state (
    user_id                 BIGINT       NOT NULL,
    current_conversation_id BIGINT       NULL,
    active_request_id       VARCHAR(64)  NULL,
    active_since            TIMESTAMPTZ  NULL,
    version                 INT          NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id)
);

COMMENT ON TABLE a_user_chat_state IS '账户当前会话指针表（账户级唯一主会话）';
COMMENT ON COLUMN a_user_chat_state.current_conversation_id IS '当前主会话ID；空=从未交流或已翻篇';
COMMENT ON COLUMN a_user_chat_state.active_request_id IS '进行中主回复的 clientRequestId；空=空闲';
COMMENT ON COLUMN a_user_chat_state.active_since IS '占用开始时间（占用超时回收的计时锚点）';
COMMENT ON COLUMN a_user_chat_state.version IS '并发版本（乐观锁预留）';

-- ---------------------------------------------------------------------
-- AI 请求回执表：clientRequestId 幂等锚点，user_id + client_request_id 唯一。
-- 回执在主模型调用前同事务创建；流结束置 SUCCESS（关联 messageId）/ FAILED；
-- 忙拒绝落 REJECTED。占用超时回收时孤儿 PROCESSING 回执置 FAILED。
-- ---------------------------------------------------------------------
CREATE TABLE a_ai_request (
    id                BIGINT       NOT NULL,
    user_id           BIGINT       NOT NULL,
    client_request_id VARCHAR(64)  NOT NULL,
    conversation_id   BIGINT       NULL,
    request_status    SMALLINT     NOT NULL,
    message_id        BIGINT       NULL,
    err_msg           VARCHAR(512) NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id),
    CONSTRAINT uk_ai_request_user_client UNIQUE (user_id, client_request_id)
);
CREATE INDEX idx_ai_request_user_time ON a_ai_request (user_id, created_at);

COMMENT ON TABLE a_ai_request IS 'AI 请求回执表（clientRequestId 幂等）';
COMMENT ON COLUMN a_ai_request.client_request_id IS '客户端请求唯一标识，重试须换新值';
COMMENT ON COLUMN a_ai_request.conversation_id IS '关联会话ID';
COMMENT ON COLUMN a_ai_request.request_status IS '状态：1处理中 2成功 3失败 4忙拒绝';
COMMENT ON COLUMN a_ai_request.message_id IS '成功轮消息ID（SUCCESS 时回填）';
COMMENT ON COLUMN a_ai_request.err_msg IS '失败/拒绝原因';

-- ---------------------------------------------------------------------
-- 消息表：一条消息 = 一轮对话（触发输入 → 工具调用 → AI 回复）
-- role = user 用户（消息/卡片）、assistant AI、system 系统自动（如标题生成）；
-- 历史类读取（上下文组装 / 标题素材 / 前端历史）默认排除 system 轮。
-- memory_allowed：落库那一刻记忆是否开启。开启=允许被记忆任务整理；关闭期间的消息任何记忆任务都读不到。
-- ---------------------------------------------------------------------
CREATE TABLE a_message (
    id               BIGINT       NOT NULL,
    conversation_id  BIGINT       NOT NULL,
    role             VARCHAR(16)  NOT NULL,
    user_content     TEXT         NULL,
    user_content_masked TEXT      NULL,
    card_id          BIGINT       NULL,
    reply            TEXT         NULL,
    tools            VARCHAR(512) NULL,
    chat_model_id    BIGINT       NULL,
    usage_log_id     BIGINT       NULL,
    refs             VARCHAR(1024) NULL,
    memory_allowed   SMALLINT     NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE INDEX idx_msg_conv ON a_message (conversation_id, id, role, memory_allowed);

COMMENT ON TABLE a_message IS '消息表（一条=一轮对话）';
COMMENT ON COLUMN a_message.role IS '触发方：user用户 assistant AI system系统自动（如标题生成）';
COMMENT ON COLUMN a_message.user_content IS '本轮输入：用户原文或卡片 prompt_text；system 轮为空';
COMMENT ON COLUMN a_message.user_content_masked IS '喂模型的净化版（展示与历史接口只回 user_content 原文）；空=回退原文（历史数据原文即当时净化前口径）';
COMMENT ON COLUMN a_message.card_id IS '便捷卡片ID：卡片发起的轮次记录来源';
COMMENT ON COLUMN a_message.reply IS 'AI 回复；NULL=本轮调用失败（用户输入仍保留）';
COMMENT ON COLUMN a_message.tools IS '本轮调用的工具清单（JSON 数组字符串，板块五前恒空）';
COMMENT ON COLUMN a_message.chat_model_id IS '文字模型ID';
COMMENT ON COLUMN a_message.usage_log_id IS '关联用量流水ID（a_usage_log.id，token 用量记录在用量表）';
COMMENT ON COLUMN a_message.refs IS 'RAG引用溯源';
COMMENT ON COLUMN a_message.memory_allowed IS '记忆标记：1落库时记忆开启；0不允许；默认0，历史消息不进入记忆';

-- ---------------------------------------------------------------------
-- 便捷卡片表：聊天输入框上方的快捷提问卡片（点击即发送固定提示词）
-- ---------------------------------------------------------------------
CREATE TABLE a_quick_card (
    id          BIGINT       NOT NULL,
    card_name   VARCHAR(32)  NOT NULL,
    prompt_text VARCHAR(512) NOT NULL,
    icon        VARCHAR(64)  NULL,
    sort_no     INT          NOT NULL DEFAULT 0,
    status      SMALLINT     NOT NULL DEFAULT 1,
    start_at    TIMESTAMPTZ  NULL,
    end_at      TIMESTAMPTZ  NULL,
    deleted     SMALLINT     NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE INDEX idx_card_status_sort ON a_quick_card (status, sort_no);

COMMENT ON TABLE a_quick_card IS '便捷卡片表';
COMMENT ON COLUMN a_quick_card.card_name IS '卡片标题';
COMMENT ON COLUMN a_quick_card.prompt_text IS '点击发送的提示词';
COMMENT ON COLUMN a_quick_card.icon IS '图标标识';
COMMENT ON COLUMN a_quick_card.sort_no IS '展示排序，小在前';
COMMENT ON COLUMN a_quick_card.status IS '状态：1上架 2下架';
COMMENT ON COLUMN a_quick_card.start_at IS '活动开始(空=常驻)';
COMMENT ON COLUMN a_quick_card.end_at IS '活动结束(空=常驻)';

-- ---------------------------------------------------------------------
-- 用量记录表：模型调用流水（配额扣减与管理端调用统计的数据源，不可变）
-- ---------------------------------------------------------------------
CREATE TABLE a_usage_log (
    id               BIGINT      NOT NULL,
    user_id          BIGINT      NOT NULL,
    model_id         BIGINT      NOT NULL,
    conversation_id  BIGINT      NULL,
    input_tokens     INT         NULL,
    cached_tokens    INT         NULL,
    output_tokens    INT         NULL,
    latency_ms       INT         NULL,
    call_status      SMALLINT    NOT NULL,
    err_msg          VARCHAR(512) NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE INDEX idx_usage_user_time ON a_usage_log (user_id, created_at);
CREATE INDEX idx_usage_model_time ON a_usage_log (model_id, created_at);

COMMENT ON TABLE a_usage_log IS '用量记录表';
COMMENT ON COLUMN a_usage_log.model_id IS '调用的模型 ID';
COMMENT ON COLUMN a_usage_log.conversation_id IS '关联会话ID';
COMMENT ON COLUMN a_usage_log.input_tokens IS '新增输入token数（未命中缓存的输入）';
COMMENT ON COLUMN a_usage_log.cached_tokens IS '缓存命中token数';
COMMENT ON COLUMN a_usage_log.output_tokens IS '输出token数';
COMMENT ON COLUMN a_usage_log.latency_ms IS '调用耗时（毫秒）';
COMMENT ON COLUMN a_usage_log.call_status IS '调用结果：1成功 2失败';
COMMENT ON COLUMN a_usage_log.err_msg IS '失败原因';

-- ---------------------------------------------------------------------
-- AI 写操作表：购票/退票 预检-确认-执行 的状态机行（2.0 服务 Tool）
-- 预检创建 PENDING；确认轮 CAS 消费转 EXECUTING；终态 SUCCESS/FAILED/UNKNOWN/CANCELLED/EXPIRED。
-- 本表是确认有效性的权威，Redis 待确认单仅为镜像。
-- ---------------------------------------------------------------------
CREATE TABLE a_ai_operation (
    id                  BIGINT        NOT NULL,
    user_id             BIGINT        NOT NULL,
    conversation_id     BIGINT        NOT NULL,
    type                SMALLINT      NOT NULL,
    confirm_id          VARCHAR(64)   NOT NULL,
    summary_text        VARCHAR(1024) NOT NULL,
    summary_snapshot    VARCHAR(2048) NOT NULL,
    summary_version     INT           NOT NULL DEFAULT 1,
    idempotency_key     VARCHAR(64)   NOT NULL,
    status              SMALLINT      NOT NULL,
    biz_no              VARCHAR(64)   NULL,
    error_code          VARCHAR(32)   NULL,
    consumed_at         TIMESTAMPTZ   NULL,
    expires_at          TIMESTAMPTZ   NOT NULL,
    execution_started_at TIMESTAMPTZ  NULL,
    execution_lease_until TIMESTAMPTZ NULL,
    recovery_attempts   INT           NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (id),
    CONSTRAINT uk_ai_operation_idem UNIQUE (idempotency_key)
);
CREATE INDEX idx_ai_operation_user_status ON a_ai_operation (user_id, status);
CREATE INDEX idx_ai_operation_conv ON a_ai_operation (conversation_id);

COMMENT ON TABLE a_ai_operation IS 'AI写操作表（购票/退票确认协议）';
COMMENT ON COLUMN a_ai_operation.type IS '操作类型：1购票 2退票';
COMMENT ON COLUMN a_ai_operation.confirm_id IS '确认摘要引用（不可猜测但非密钥，明文保存支持换设备恢复；日志不打印）';
COMMENT ON COLUMN a_ai_operation.summary_text IS '服务端模板渲染的确认摘要文本（模型不参与定价）';
COMMENT ON COLUMN a_ai_operation.summary_snapshot IS '摘要业务快照JSON（执行复检与幂等复核的比对基准）';
COMMENT ON COLUMN a_ai_operation.summary_version IS '摘要版本（防旧confirmId确认新摘要）';
COMMENT ON COLUMN a_ai_operation.idempotency_key IS '业务幂等键（=operationId，member写接口按此去重）';
COMMENT ON COLUMN a_ai_operation.status IS '状态：0待确认 1执行中 2成功 3失败 4结果不明 5已取消 6已过期';
COMMENT ON COLUMN a_ai_operation.biz_no IS '业务单号（订单号/退款批次号）';
COMMENT ON COLUMN a_ai_operation.consumed_at IS '确认令牌消费时间（CAS成功即写入）';
COMMENT ON COLUMN a_ai_operation.expires_at IS '确认摘要失效时间（默认5分钟，独立计时）';
COMMENT ON COLUMN a_ai_operation.execution_lease_until IS '执行租约到期时间（崩溃后恢复任务据此回收）';
COMMENT ON COLUMN a_ai_operation.recovery_attempts IS '恢复任务已尝试次数';

-- ---------------------------------------------------------------------
-- 记忆笔记表：每账户一行，一篇 md 记近期可能需要的事与待验证的事，也是深记忆的候选。
-- ---------------------------------------------------------------------
CREATE TABLE a_memory_note (
    user_id          BIGINT      NOT NULL,
    content          TEXT        NOT NULL DEFAULT '',
    note_covered_id  BIGINT      NULL,
    pending_rounds   INT         NOT NULL DEFAULT 0,
    version          INT         NOT NULL DEFAULT 0,
    deleted          SMALLINT    NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id)
);

COMMENT ON TABLE a_memory_note IS '记忆笔记表（属于账户不属于会话，会话归档不影响）';
COMMENT ON COLUMN a_memory_note.content IS '记忆笔记 md：每条带记录时间、状态、依据，具体格式由记忆 AI 决定';
COMMENT ON COLUMN a_memory_note.note_covered_id IS '笔记已整理到的消息 id（指针）：笔记更新成功后移到本次读到的最后一条可分析消息';
COMMENT ON COLUMN a_memory_note.pending_rounds IS '可分析且未触发的用户轮数：随消息落库加一，达到更新轮数并入队后清零';
COMMENT ON COLUMN a_memory_note.version IS '乐观锁版本，记忆任务与用户编辑防旧写';
COMMENT ON COLUMN a_memory_note.deleted IS '逻辑删除：仅注销数据清理置 1';

-- ---------------------------------------------------------------------
-- 深记忆表：每账户一行，一篇 md 记人物画像与确定的事（含近期已确定的变化）。
-- ---------------------------------------------------------------------
CREATE TABLE a_user_memory_deep (
    user_id           BIGINT      NOT NULL,
    content           TEXT        NOT NULL DEFAULT '',
    dream_covered_id  BIGINT      NULL,
    last_dream_at     TIMESTAMPTZ NULL,
    dream_model_id    BIGINT      NULL,
    version           INT         NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id)
);

COMMENT ON TABLE a_user_memory_deep IS '深记忆表（每账户一篇，仅 dream 写入）';
COMMENT ON COLUMN a_user_memory_deep.content IS '深记忆 md：人物画像 + 确定的事，不出现不确定的内容';
COMMENT ON COLUMN a_user_memory_deep.dream_covered_id IS 'dream 已整理到的消息 id（指针）：dream 成功后移到本次读到的最后一条可分析消息';
COMMENT ON COLUMN a_user_memory_deep.last_dream_at IS '上次 dream 成功时间（同一账户两次 dream 最小间隔的计时锚点）';
COMMENT ON COLUMN a_user_memory_deep.dream_model_id IS '最近一次写入深记忆的记忆 AI 模型，可与聊天模型不同';
COMMENT ON COLUMN a_user_memory_deep.version IS '乐观锁版本，dream 与用户编辑防旧写';

-- ---------------------------------------------------------------------
-- 记忆设置表：总开关 + 单调递增纪元（清空/关闭时递增，作废在途记忆任务防复活）。
-- ---------------------------------------------------------------------
CREATE TABLE a_user_memory_setting (
    user_id       BIGINT      NOT NULL,
    enabled       SMALLINT    NOT NULL DEFAULT 1,
    version       INT         NOT NULL DEFAULT 0,
    memory_epoch  INT         NOT NULL DEFAULT 0,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id)
);

COMMENT ON TABLE a_user_memory_setting IS '账户记忆设置表（总开关默认开启）';
COMMENT ON COLUMN a_user_memory_setting.enabled IS '总开关：1开启 2关闭（关闭不整理不注入，已有内容保留）';
COMMENT ON COLUMN a_user_memory_setting.memory_epoch IS '记忆纪元：清空/关闭时递增，入队时不一致的记忆任务放弃';

-- ---------------------------------------------------------------------
-- 记忆任务 Outbox 表：笔记更新任务与消息落库同事务提交，dream 任务由定时扫描提交；Relay 投递 MQ，防丢防重。
-- ---------------------------------------------------------------------
CREATE TABLE a_memory_task_outbox (
    id               BIGINT        NOT NULL,
    user_id          BIGINT        NOT NULL,
    conversation_id  BIGINT        NOT NULL,
    request_id       VARCHAR(64)   NOT NULL,
    task_type        VARCHAR(32)   NOT NULL,
    memory_epoch     INT           NULL,
    payload          VARCHAR(1024) NOT NULL,
    status           SMALLINT      NOT NULL DEFAULT 0,
    attempts         INT           NOT NULL DEFAULT 0,
    next_retry_at    TIMESTAMPTZ   NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_memory_outbox ON a_memory_task_outbox (user_id, request_id, task_type);
CREATE INDEX idx_memory_outbox_status ON a_memory_task_outbox (status, next_retry_at);

COMMENT ON TABLE a_memory_task_outbox IS '记忆任务Outbox表（笔记更新/dream）';
COMMENT ON COLUMN a_memory_task_outbox.task_type IS '任务类型：MEMORY_NOTE_UPDATE笔记更新/MEMORY_DREAM深记忆整理';
COMMENT ON COLUMN a_memory_task_outbox.memory_epoch IS '入队时记忆纪元，消费与写入前比对，不一致则放弃';
COMMENT ON COLUMN a_memory_task_outbox.payload IS '最小任务数据JSON（消息id），消费端按 userId 回查已落库内容';
COMMENT ON COLUMN a_memory_task_outbox.status IS '状态：0待投递 1已投递 2已消费 3失败';

-- ---------------------------------------------------------------------
-- 对话节点树：根为路由节点，其余为业务节点，parent_id=0 即根
-- description 非空时会原样进入上级路由提示词，业务节点必填
-- 确认协议不入库：由确认流程与 a_ai_operation.type 承担，节点与工具都不存
-- 提示词不入库：提示词挂在 a_prompt.node_id 上，每个节点有且只有一行
-- root / chat 不可删、不可停用、不可改标识，由代码常量 PROTECTED_NODE_KEYS 拦截，本表不存标记
-- ---------------------------------------------------------------------
CREATE TABLE a_node
(
    id            BIGINT       NOT NULL,
    parent_id     BIGINT       NOT NULL DEFAULT 0,
    ancestors     VARCHAR(255) NOT NULL DEFAULT '0',
    node_key      VARCHAR(32)  NOT NULL,
    node_name     VARCHAR(64)  NOT NULL,
    node_type     SMALLINT     NOT NULL,
    description   VARCHAR(255) NULL,
    trigger_words VARCHAR(255) NULL,
    inject_memory SMALLINT     NOT NULL DEFAULT 0,
    fsm_state     VARCHAR(32)  NULL,
    sort_no       INT          NOT NULL DEFAULT 0,
    status        SMALLINT     NOT NULL DEFAULT 1,
    deleted       SMALLINT     NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);

COMMENT ON TABLE a_node IS '对话节点树';
COMMENT ON COLUMN a_node.id IS '主键';
COMMENT ON COLUMN a_node.parent_id IS '上级节点 ID（0 为根）';
COMMENT ON COLUMN a_node.ancestors IS '祖先节点 ID 链（逗号分隔）';
COMMENT ON COLUMN a_node.node_key IS '节点标识（全局唯一）';
COMMENT ON COLUMN a_node.node_name IS '节点名称';
COMMENT ON COLUMN a_node.node_type IS '节点类型（1 路由 / 2 业务）';
COMMENT ON COLUMN a_node.description IS '节点说明';
COMMENT ON COLUMN a_node.trigger_words IS '强制切换词（逗号分隔）';
COMMENT ON COLUMN a_node.inject_memory IS '是否注入长期记忆（1 是 / 0 否）';
COMMENT ON COLUMN a_node.fsm_state IS 'FSM 状态（CHAT 普通交流 / QUERY_FILLING 查票填单 / BUY_AGENT 购票 / REFUND_AGENT 退票）';
COMMENT ON COLUMN a_node.sort_no IS '排序号';
COMMENT ON COLUMN a_node.status IS '状态（1 启用 / 2 停用）';
COMMENT ON COLUMN a_node.deleted IS '是否逻辑删除（1 是 / 0 否）';
COMMENT ON COLUMN a_node.created_at IS '创建时间';
COMMENT ON COLUMN a_node.updated_at IS '更新时间';

-- ---------------------------------------------------------------------
-- 节点工具挂载：一行表示一个节点允许调用一个工具
-- 是否真正生效还要看 a_tool.status 与 a_tool.missing，本表只存允许关系
-- ---------------------------------------------------------------------
CREATE TABLE a_node_tool
(
    id         BIGINT      NOT NULL,
    node_id    BIGINT      NOT NULL,
    tool_name  VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_node_tool ON a_node_tool (node_id, tool_name);

COMMENT ON TABLE a_node_tool IS '节点工具挂载关系';
COMMENT ON COLUMN a_node_tool.id IS '主键';
COMMENT ON COLUMN a_node_tool.node_id IS '节点 ID（a_node.id）';
COMMENT ON COLUMN a_node_tool.tool_name IS '工具名（a_tool.tool_name）';
COMMENT ON COLUMN a_node_tool.created_at IS '创建时间';

-- ---------------------------------------------------------------------
-- 工具注册表：启动时与代码对账，缺行补、多余行标 missing
-- 后台可改的只有 description 与 status，其余列以代码注解为准
-- 能否挂到对话节点由代码常量 MOUNTABLE_GROUPS 决定，本表不存
-- ---------------------------------------------------------------------
CREATE TABLE a_tool
(
    id           BIGINT       NOT NULL,
    tool_name    VARCHAR(64)  NOT NULL,
    tool_group   VARCHAR(64)  NOT NULL,
    display_name VARCHAR(64)  NOT NULL,
    description  VARCHAR(512) NULL,
    risk_level   SMALLINT     NOT NULL DEFAULT 1,
    missing      SMALLINT     NOT NULL DEFAULT 0,
    sort_no      INT          NOT NULL DEFAULT 0,
    status       SMALLINT     NOT NULL DEFAULT 1,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_tool_name ON a_tool (tool_name);

COMMENT ON TABLE a_tool IS '工具注册表';
COMMENT ON COLUMN a_tool.id IS '主键';
COMMENT ON COLUMN a_tool.tool_name IS '工具名（对应代码 @Tool 方法名）';
COMMENT ON COLUMN a_tool.tool_group IS '工具组编码（ToolGroup 枚举）';
COMMENT ON COLUMN a_tool.display_name IS '显示名称';
COMMENT ON COLUMN a_tool.description IS '后台说明';
COMMENT ON COLUMN a_tool.risk_level IS '读写级别（1 只读 / 2 写）';
COMMENT ON COLUMN a_tool.missing IS '代码中是否已无此工具（1 是 / 0 否）';
COMMENT ON COLUMN a_tool.sort_no IS '排序号';
COMMENT ON COLUMN a_tool.status IS '状态（1 启用 / 2 停用）';
COMMENT ON COLUMN a_tool.created_at IS '创建时间';
COMMENT ON COLUMN a_tool.updated_at IS '更新时间';

-- ---------------------------------------------------------------------
-- 提示词：节点的衍生表，每个节点有且只有一行；记忆与其他提示词不属于任何节点
-- 节点提示词的 name 冗余节点名称，改名时同步；记忆提示词由代码按 name 查询
-- 是否生效跟随节点状态，本表不存状态；正文由应用层保证非空，没有内置模板可回落
-- 与节点同一生命周期：本表不存逻辑删除标记，节点删除时提示词与历史版本一并物理删除
-- 记忆与其他提示词由 SQL 手工新增，管理端不提供新增与删除
-- ---------------------------------------------------------------------
CREATE TABLE a_prompt
(
    id            BIGINT       NOT NULL,
    node_id       BIGINT       NULL,
    name          VARCHAR(64)  NOT NULL,
    prompt_type   SMALLINT     NOT NULL,
    system_prompt TEXT         NOT NULL DEFAULT '',
    user_prompt   TEXT         NOT NULL DEFAULT '',
    version       INT          NOT NULL DEFAULT 1,
    remark        VARCHAR(255) NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
-- 节点提示词按 node_id 唯一（NULL 不参与唯一，记忆与其他提示词可多行）
-- 记忆与其他提示词按 name 唯一：代码按名称查询，不能有歧义
CREATE UNIQUE INDEX uk_prompt_node ON a_prompt (node_id);
CREATE UNIQUE INDEX uk_prompt_name ON a_prompt (name) WHERE node_id IS NULL;

COMMENT ON TABLE a_prompt IS '提示词';
COMMENT ON COLUMN a_prompt.id IS '主键';
COMMENT ON COLUMN a_prompt.node_id IS '节点 ID（记忆与其他提示词为空）';
COMMENT ON COLUMN a_prompt.name IS '名称';
COMMENT ON COLUMN a_prompt.prompt_type IS '提示词类型（1 路由 / 2 业务 / 3 记忆 / 4 其他）';
COMMENT ON COLUMN a_prompt.system_prompt IS 'system 提示词正文';
COMMENT ON COLUMN a_prompt.user_prompt IS 'user 提示词正文';
COMMENT ON COLUMN a_prompt.version IS '版本号';
COMMENT ON COLUMN a_prompt.remark IS '最近一次变更说明';
COMMENT ON COLUMN a_prompt.created_at IS '创建时间';
COMMENT ON COLUMN a_prompt.updated_at IS '更新时间';

-- ---------------------------------------------------------------------
-- 提示词历史版本：只增不改，回滚是用旧内容生成一个新版本
-- ---------------------------------------------------------------------
CREATE TABLE a_prompt_version
(
    id            BIGINT      NOT NULL,
    prompt_id     BIGINT      NOT NULL,
    version       INT         NOT NULL,
    system_prompt TEXT        NOT NULL,
    user_prompt   TEXT        NOT NULL,
    operator_id   BIGINT      NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_prompt_version ON a_prompt_version (prompt_id, version);

COMMENT ON TABLE a_prompt_version IS '提示词历史版本';
COMMENT ON COLUMN a_prompt_version.id IS '主键';
COMMENT ON COLUMN a_prompt_version.prompt_id IS '提示词 ID（a_prompt.id）';
COMMENT ON COLUMN a_prompt_version.version IS '版本号';
COMMENT ON COLUMN a_prompt_version.system_prompt IS 'system 提示词正文';
COMMENT ON COLUMN a_prompt_version.user_prompt IS 'user 提示词正文';
COMMENT ON COLUMN a_prompt_version.operator_id IS '操作人 ID';
COMMENT ON COLUMN a_prompt_version.created_at IS '创建时间';