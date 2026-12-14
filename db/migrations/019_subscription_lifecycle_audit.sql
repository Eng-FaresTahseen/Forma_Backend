-- 019 (Milestone 3C-3B): subscription lifecycle audit metadata. Idempotent; touches only subscription_audit.
-- Adds nullable term metadata (older rows keep NULLs) and allows the action PLAN_CHANGED. users, subscription_term,
-- requests and redemption codes are not modified.
ALTER TABLE subscription_audit ADD COLUMN IF NOT EXISTS term_id          uuid;
ALTER TABLE subscription_audit ADD COLUMN IF NOT EXISTS billing_interval varchar(16);
ALTER TABLE subscription_audit ADD COLUMN IF NOT EXISTS price_amount     numeric(12,2);
ALTER TABLE subscription_audit ADD COLUMN IF NOT EXISTS price_currency   varchar(3);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint
                WHERE conname = 'ck_subaudit_action' AND conrelid = 'subscription_audit'::regclass
                  AND pg_get_constraintdef(oid) NOT LIKE '%PLAN_CHANGED%') THEN
        ALTER TABLE subscription_audit DROP CONSTRAINT ck_subaudit_action;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                    WHERE conname = 'ck_subaudit_action' AND conrelid = 'subscription_audit'::regclass) THEN
        ALTER TABLE subscription_audit ADD CONSTRAINT ck_subaudit_action
            CHECK (action IN ('REQUEST_APPROVED','ACTIVATE','EXTEND','DEACTIVATE','CODE_REDEEMED','PLAN_CHANGED'));
    END IF;
    -- A Hibernate-generated enum CHECK (ddl-auto=update) would reject PLAN_CHANGED; ck_subaudit_action replaces it.
    ALTER TABLE subscription_audit DROP CONSTRAINT IF EXISTS subscription_audit_action_check;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subaudit_price' AND conrelid = 'subscription_audit'::regclass) THEN
        ALTER TABLE subscription_audit ADD CONSTRAINT ck_subaudit_price
            CHECK ((price_amount IS NULL AND price_currency IS NULL) OR (price_amount IS NOT NULL AND price_currency IS NOT NULL AND price_amount >= 0));
    END IF;
END $$;
