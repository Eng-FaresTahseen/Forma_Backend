-- Milestone 2C-1: shared AI scheduler tickets (coordination metadata only; no prompts, images or answers).
-- Idempotent. Mirrors entity/common/AiJob. Hibernate ddl-auto=update can also create the table from the entity,
-- but only this script adds the check constraints reliably. Numbers 001-003 were created in earlier milestones.

CREATE TABLE IF NOT EXISTS ai_job (
    id                      uuid         PRIMARY KEY,
    user_id                 uuid         NOT NULL,
    plan                    varchar(16)  NOT NULL,
    feature                 varchar(32)  NOT NULL,
    capability              varchar(16)  NOT NULL,
    priority_boost_seconds  integer      NOT NULL,
    status                  varchar(16)  NOT NULL,
    owner_instance          varchar(40)  NOT NULL,
    enqueued_at             timestamptz  NOT NULL,
    deadline_at             timestamptz  NOT NULL,
    claimed_at              timestamptz,
    started_at              timestamptz,
    lease_expires_at        timestamptz,
    finished_at             timestamptz,
    attempts                integer      NOT NULL DEFAULT 0,
    outcome                 varchar(32)
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_job_status') THEN
        ALTER TABLE ai_job ADD CONSTRAINT ck_ai_job_status CHECK (status IN
            ('QUEUED','GRANTED','RUNNING','COMPLETED','FAILED','CANCELLED','TIMED_OUT','EXPIRED','REJECTED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_job_numbers') THEN
        ALTER TABLE ai_job ADD CONSTRAINT ck_ai_job_numbers CHECK (attempts >= 0 AND priority_boost_seconds >= 0);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_ai_job_status_enqueued ON ai_job (status, enqueued_at);
CREATE INDEX IF NOT EXISTS idx_ai_job_user_status     ON ai_job (user_id, status);
CREATE INDEX IF NOT EXISTS idx_ai_job_finished        ON ai_job (finished_at);
