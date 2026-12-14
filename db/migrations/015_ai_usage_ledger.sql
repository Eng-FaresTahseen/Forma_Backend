-- Milestone 3C-2B: persistent monthly AI usage ledger (one row per user per period). Forward-only, idempotent, one transaction.
-- Mirrors entity/common/AiUsageLedger. Derived from ai_usage_event (3B) by idempotent recomputation (SET, never ADD);
-- it never changes ai_usage_event, users, plans or entitlements. No reservation columns (3C-2C). No backfill is run here:
-- see docs/AI_USAGE_LEDGER_3C2B.md (call the refresh to fill any month; re-running is safe).
-- Never run against production without a backup/snapshot.

BEGIN;

CREATE TABLE IF NOT EXISTS ai_usage_ledger (
    id                    uuid          PRIMARY KEY,
    user_id               uuid          NOT NULL,
    period_start          timestamptz   NOT NULL,   -- inclusive; local midnight on the 1st in coach.quota-timezone
    period_end            timestamptz   NOT NULL,   -- exclusive; start of the next period
    input_tokens          bigint        NOT NULL DEFAULT 0,  -- USER dimension: completed operations only (ACTUAL usage)
    output_tokens         bigint        NOT NULL DEFAULT 0,
    total_tokens          bigint        NOT NULL DEFAULT 0,
    completed_operations  bigint        NOT NULL DEFAULT 0,  -- operations with a successful attempt
    unmetered_operations  bigint        NOT NULL DEFAULT 0,  -- completed, but usage not ACTUAL: counted, 0 tokens added
    provider_attempts     bigint        NOT NULL DEFAULT 0,  -- PROVIDER dimension: every attempt incl. failed/retries
    provider_cost_usd     numeric(20,10) NOT NULL DEFAULT 0, -- recognized cost of all attempts (a FLOOR: unknown excluded)
    unknown_cost_attempts bigint        NOT NULL DEFAULT 0,  -- attempts whose cost is UNKNOWN (never counted as zero)
    created_at            timestamptz   NOT NULL,
    updated_at            timestamptz   NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_ai_usage_ledger_user_period') THEN
        ALTER TABLE ai_usage_ledger ADD CONSTRAINT uk_ai_usage_ledger_user_period UNIQUE (user_id, period_start);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_ai_usage_ledger_user') THEN
        ALTER TABLE ai_usage_ledger ADD CONSTRAINT fk_ai_usage_ledger_user
            FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_usage_ledger_period') THEN
        ALTER TABLE ai_usage_ledger ADD CONSTRAINT ck_ai_usage_ledger_period CHECK (period_end > period_start);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_usage_ledger_nonneg') THEN
        ALTER TABLE ai_usage_ledger ADD CONSTRAINT ck_ai_usage_ledger_nonneg CHECK (
            input_tokens >= 0 AND output_tokens >= 0 AND total_tokens >= 0 AND completed_operations >= 0
            AND unmetered_operations >= 0 AND unmetered_operations <= completed_operations
            AND provider_attempts >= 0 AND provider_cost_usd >= 0 AND unknown_cost_attempts >= 0);
    END IF;
END $$;

-- Period lookups across users (admin/reconciliation); the unique key already serves (user_id, period_start).
CREATE INDEX IF NOT EXISTS idx_ai_usage_ledger_period ON ai_usage_ledger (period_start);

-- The aggregation filters ai_usage_event by (user_id, created_at) [idx_ai_usage_user_created] and by operation_id.

COMMIT;
