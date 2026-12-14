-- Milestone 3C-2C: monthly AI quota reservations. Forward-only, idempotent, one transaction.
-- Mirrors entity/common/AiQuotaReservation and the pending columns of AiUsageLedger. Settled usage stays in the 3C-2B
-- columns; pending (reserved, not yet settled) amounts live ONLY in pending_tokens / pending_cost_usd.
-- Nothing reads these tables from the AI request pipeline yet. Never run against production without a backup/snapshot.

BEGIN;

ALTER TABLE ai_usage_ledger ADD COLUMN IF NOT EXISTS pending_tokens   bigint         NOT NULL DEFAULT 0;
ALTER TABLE ai_usage_ledger ADD COLUMN IF NOT EXISTS pending_cost_usd numeric(20,10) NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS ai_quota_reservation (
    id                uuid           PRIMARY KEY,
    user_id           uuid           NOT NULL,
    ledger_id         uuid           NOT NULL,   -- fixes user AND monthly period (ledger is unique per user+period)
    feature           varchar(32)    NOT NULL,
    reserved_tokens   bigint         NOT NULL,
    reserved_cost_usd numeric(20,10) NOT NULL,
    status            varchar(16)    NOT NULL,
    idempotency_key   varchar(128),
    created_at        timestamptz    NOT NULL,
    expires_at        timestamptz    NOT NULL,
    closed_at         timestamptz                -- release / settlement time
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_usage_ledger_pending') THEN
        ALTER TABLE ai_usage_ledger ADD CONSTRAINT ck_ai_usage_ledger_pending
            CHECK (pending_tokens >= 0 AND pending_cost_usd >= 0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_ai_quota_res_user') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT fk_ai_quota_res_user
            FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_ai_quota_res_ledger') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT fk_ai_quota_res_ledger
            FOREIGN KEY (ledger_id) REFERENCES ai_usage_ledger (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_quota_res_amounts') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT ck_ai_quota_res_amounts
            CHECK (reserved_tokens > 0 AND reserved_cost_usd > 0 AND expires_at > created_at);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_quota_res_status') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT ck_ai_quota_res_status
            CHECK (status IN ('RESERVED','RELEASED','SETTLED') AND ((status = 'RESERVED') = (closed_at IS NULL)));
    END IF;
    -- NULL keys never conflict in PostgreSQL, so a plain unique constraint = "one reservation per (user, key)".
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_ai_quota_res_user_key') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT uk_ai_quota_res_user_key UNIQUE (user_id, idempotency_key);
    END IF;
END $$;

-- Reaper: only open reservations are ever scanned.
CREATE INDEX IF NOT EXISTS idx_ai_quota_res_open_expiry ON ai_quota_reservation (expires_at) WHERE status = 'RESERVED';
CREATE INDEX IF NOT EXISTS idx_ai_quota_res_ledger ON ai_quota_reservation (ledger_id);

COMMIT;
