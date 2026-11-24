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

COMMENT ON COLUMN a_message.memory_allowed IS '记忆标记：1落库时记忆开启（允许被整理）0不允许（关闭期间的轮次任何记忆任务都读不到）；默认0，历史消息不进入记忆';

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

COMMIT;
