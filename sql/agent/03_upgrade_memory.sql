-- =====================================================================
-- ntrain_agent 存量库升级：长期记忆重设计（三层记忆）
--
-- 适用：升级前已建库的环境，在旧库上执行一次（可重复执行）。
-- 新建库不需要执行本脚本，01_schema.sql 已是最新结构。
-- 设计见 doc/design/agent/记忆设计.md。
--
-- 注意：第 5 步删除旧的行式长期记忆表，其中已有内容如需保留，请先导出再执行；
--       暂不删除可注释掉第 5 步，新代码不再读写这两张表。
-- =====================================================================

BEGIN;

-- ---------------------------------------------------------------------
-- 1. 消息表加记忆标记：历史消息一律为 0（不进入记忆），升级后新落库的轮次按开关写入
-- ---------------------------------------------------------------------
ALTER TABLE a_message ADD COLUMN IF NOT EXISTS memory_allowed SMALLINT NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS idx_msg_memory ON a_message (memory_allowed, id);

COMMENT ON COLUMN a_message.memory_allowed IS '记忆标记：1落库时记忆开启；0不允许；默认0，历史消息不进入记忆';

-- ---------------------------------------------------------------------
-- 2. 记忆笔记表、深记忆表（结构同 01_schema.sql）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS a_memory_note (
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
CREATE TABLE IF NOT EXISTS a_user_memory_deep (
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

-- ---------------------------------------------------------------------
-- 3. 会话摘要停用（摘要由记忆笔记取代）
-- ---------------------------------------------------------------------
ALTER TABLE a_conversation DROP COLUMN IF EXISTS summary;
ALTER TABLE a_conversation DROP COLUMN IF EXISTS summary_message_id;

-- ---------------------------------------------------------------------
-- 4. 旧的提炼/摘要任务作废：两类消费者已下线，未完成的任务置失败（3），不再投递
-- ---------------------------------------------------------------------
UPDATE a_memory_task_outbox
   SET status = 3, updated_at = now()
 WHERE task_type IN ('MEMORY_EXTRACTION', 'CONVERSATION_SUMMARY')
   AND status IN (0, 1);

-- ---------------------------------------------------------------------
-- 5. 删除旧的行式长期记忆表（不做迁移，存量内容直接弃置）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS a_user_memory_audit;
DROP TABLE IF EXISTS a_user_memory;

-- ---------------------------------------------------------------------
-- 6. 注释与 01_schema.sql 对齐：两张新表补上注释，任务表与设置表里还在说提炼、摘要的注释改掉
-- ---------------------------------------------------------------------
COMMENT ON TABLE a_memory_note IS '记忆笔记表（属于账户不属于会话，会话归档不影响）';
COMMENT ON COLUMN a_memory_note.content IS '记忆笔记 md：每条带记录时间、状态、依据，具体格式由记忆 AI 决定';
COMMENT ON COLUMN a_memory_note.note_covered_id IS '笔记已整理到的消息 id（指针）：笔记更新成功后移到本次读到的最后一条可分析消息';
COMMENT ON COLUMN a_memory_note.pending_rounds IS '可分析且未触发的用户轮数：随消息落库加一，达到更新轮数并入队后清零';
COMMENT ON COLUMN a_memory_note.version IS '乐观锁版本，记忆任务与用户编辑防旧写';
COMMENT ON COLUMN a_memory_note.deleted IS '逻辑删除：仅注销数据清理置 1';

COMMENT ON TABLE a_user_memory_deep IS '深记忆表（每账户一篇，仅 dream 写入）';
COMMENT ON COLUMN a_user_memory_deep.content IS '深记忆 md：人物画像 + 确定的事，不出现不确定的内容';
COMMENT ON COLUMN a_user_memory_deep.dream_covered_id IS 'dream 已整理到的消息 id（指针）：dream 成功后移到本次读到的最后一条可分析消息';
COMMENT ON COLUMN a_user_memory_deep.last_dream_at IS '上次 dream 成功时间（同一账户两次 dream 最小间隔的计时锚点）';
COMMENT ON COLUMN a_user_memory_deep.dream_model_id IS '最近一次写入深记忆的记忆 AI 模型，可与聊天模型不同';
COMMENT ON COLUMN a_user_memory_deep.version IS '乐观锁版本，dream 与用户编辑防旧写';

COMMENT ON TABLE a_memory_task_outbox IS '记忆任务Outbox表（笔记更新/dream）';
COMMENT ON COLUMN a_memory_task_outbox.task_type IS '任务类型：MEMORY_NOTE_UPDATE笔记更新/MEMORY_DREAM深记忆整理';
COMMENT ON COLUMN a_memory_task_outbox.memory_epoch IS '入队时记忆纪元，消费与写入前比对，不一致则放弃';
COMMENT ON COLUMN a_memory_task_outbox.payload IS '最小任务数据JSON（消息id），消费端按 userId 回查已落库内容';

COMMENT ON COLUMN a_user_memory_setting.enabled IS '总开关：1开启 2关闭（关闭不整理不注入，已有内容保留）';
COMMENT ON COLUMN a_user_memory_setting.memory_epoch IS '记忆纪元：清空/关闭时递增，入队时不一致的记忆任务放弃';

COMMIT;
