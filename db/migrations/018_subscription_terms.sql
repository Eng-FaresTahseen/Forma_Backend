-- Milestone 3C-3A: per-user subscription TERM records (monthly / annual / legacy custom). Idempotent, one transaction.
-- Mirrors entity/subscription/SubscriptionTerm. NEVER run against production without a backup/snapshot.
-- Additive only: users.subscription_plan / subscription_expires_at, subscription_audit, subscription_request,
-- pro_redemption_code and plan_catalogue are NOT modified. users.* stays the effective-plan source until 3C-3B.
-- Backfill: every user with a stored PRO/PREMIUM plan and no term yet gets ONE 'CUSTOM' term carrying the existing expiry.
-- The original term length and price cannot be established, so interval = CUSTOM and price_amount/currency = NULL (no guessing).

BEGIN;

CREATE TABLE IF NOT EXISTS subscription_term (
    id                   uuid          PRIMARY KEY,
    user_id              uuid          NOT NULL,
    plan_code            varchar(16)   NOT NULL,
    billing_interval     varchar(16)   NOT NULL,
    status               varchar(16)   NOT NULL,
    source               varchar(24)   NOT NULL,
    started_at           timestamptz   NOT NULL,
    current_period_start timestamptz   NOT NULL,
    current_period_end   timestamptz,
    activated_at         timestamptz,
    canceled_at          timestamptz,
    price_amount         numeric(12,2),
    price_currency       varchar(3),
    created_at           timestamptz   NOT NULL,
    updated_at           timestamptz   NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_subterm_user') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT fk_subterm_user
            FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_subterm_plan') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT fk_subterm_plan
            FOREIGN KEY (plan_code) REFERENCES plan_catalogue (code);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_interval') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_interval
            CHECK (billing_interval IN ('MONTHLY', 'ANNUAL', 'CUSTOM'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_status') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_status
            CHECK (status IN ('ACTIVE', 'EXPIRED', 'CANCELED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_source') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_source
            CHECK (source IN ('ADMIN', 'REQUEST_APPROVAL', 'REDEMPTION', 'PURCHASE', 'LEGACY'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_period') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_period
            CHECK (current_period_end IS NULL OR current_period_end > current_period_start);
    END IF;
    -- a monthly/annual term always has a real end; only a legacy CUSTOM term may be open-ended
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_end_required') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_end_required
            CHECK (billing_interval = 'CUSTOM' OR current_period_end IS NOT NULL);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_price') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_price
            CHECK ((price_amount IS NULL AND price_currency IS NULL)
                OR (price_amount IS NOT NULL AND price_amount >= 0 AND price_currency IS NOT NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subterm_canceled') THEN
        ALTER TABLE subscription_term ADD CONSTRAINT ck_subterm_canceled
            CHECK ((status = 'CANCELED') = (canceled_at IS NOT NULL));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_subterm_user_created ON subscription_term (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_subterm_status_end   ON subscription_term (status, current_period_end);
-- at most ONE active term per user (also protects the backfill from creating duplicates)
CREATE UNIQUE INDEX IF NOT EXISTS uk_subterm_one_active ON subscription_term (user_id) WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------- backfill (legacy: one CUSTOM term per stored PRO user)
INSERT INTO subscription_term (id, user_id, plan_code, billing_interval, status, source, started_at, current_period_start,
                               current_period_end, activated_at, canceled_at, price_amount, price_currency, created_at, updated_at)
SELECT gen_random_uuid(), u.id, 'PRO', 'CUSTOM',
       CASE WHEN u.subscription_expires_at IS NULL OR u.subscription_expires_at > now() THEN 'ACTIVE' ELSE 'EXPIRED' END,
       COALESCE(CASE a.action WHEN 'REQUEST_APPROVED' THEN 'REQUEST_APPROVAL' WHEN 'CODE_REDEEMED' THEN 'REDEMPTION'
                              WHEN 'ACTIVATE' THEN 'ADMIN' WHEN 'EXTEND' THEN 'ADMIN' END, 'LEGACY'),
       LEAST(COALESCE(a.created_at, u.created_at, now()), COALESCE(u.subscription_expires_at, now()) - interval '1 second'),
       LEAST(COALESCE(a.created_at, u.created_at, now()), COALESCE(u.subscription_expires_at, now()) - interval '1 second'),
       u.subscription_expires_at,
       a.created_at, NULL, NULL, NULL, now(), now()
FROM users u
LEFT JOIN LATERAL (
    SELECT s.action, s.created_at FROM subscription_audit s
    WHERE s.user_id = u.id AND s.new_plan IN ('PRO', 'PREMIUM') AND s.action <> 'DEACTIVATE'
    ORDER BY s.created_at DESC LIMIT 1
) a ON true
WHERE u.subscription_plan IN ('PRO', 'PREMIUM')
  AND NOT EXISTS (SELECT 1 FROM subscription_term t WHERE t.user_id = u.id);

COMMIT;
