-- Milestone 3C-2D: settlement / reconciliation metadata on ai_quota_reservation. Forward-only, idempotent, one transaction.
-- Settled USAGE is never stored here: the monthly ledger stays derived from ai_usage_event (3C-2B). These columns only record
-- how a reservation was closed, its reconciliation deltas and any overage, for monitoring. Never run against production without a backup.

BEGIN;

ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS operation_id        uuid;          -- logical operation (ai_usage_event.operation_id)
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS outcome             varchar(20);   -- SUCCESS | FAILED_BILLABLE (NULL while open / released)
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS usage_accuracy      varchar(12);   -- ACTUAL | ESTIMATED | UNKNOWN (as reported by the caller)
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS cost_status         varchar(12);   -- KNOWN | UNKNOWN
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS actual_input_tokens  bigint;
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS actual_output_tokens bigint;
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS actual_total_tokens  bigint;       -- NULL = unknown (never 0)
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS actual_cost_usd      numeric(20,10); -- NULL = unknown (never 0)
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS token_delta          bigint;        -- charged - reserved (NULL = unknown)
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS cost_delta_usd       numeric(20,10);
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS released_tokens      bigint;        -- unused capacity given back
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS released_cost_usd    numeric(20,10);
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS overage_tokens       bigint         NOT NULL DEFAULT 0;
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS overage_cost_usd     numeric(20,10) NOT NULL DEFAULT 0;
ALTER TABLE ai_quota_reservation ADD COLUMN IF NOT EXISTS provider_attempts    integer;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_quota_res_overage') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT ck_ai_quota_res_overage
            CHECK (overage_tokens >= 0 AND overage_cost_usd >= 0);
    END IF;
    -- one logical operation can settle at most one reservation (NULLs never conflict)
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_ai_quota_res_user_operation') THEN
        ALTER TABLE ai_quota_reservation ADD CONSTRAINT uk_ai_quota_res_user_operation UNIQUE (user_id, operation_id);
    END IF;
END $$;

-- Monitoring: only reservations that exceeded their reservation.
CREATE INDEX IF NOT EXISTS idx_ai_quota_res_overage ON ai_quota_reservation (closed_at) WHERE overage_tokens > 0 OR overage_cost_usd > 0;

COMMIT;
