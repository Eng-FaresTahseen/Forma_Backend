-- 020 (Milestone 3C-3C): subscription expiration processing. Idempotent; no data is modified.
-- 1) Allows the audit action EXPIRED (written by the expiry sweep; actor = the all-zero system id, no foreign key exists on actor_id).
-- 2) Partial index so the sweep finds users with a stored Pro expiry without scanning users.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint
                WHERE conname = 'ck_subaudit_action' AND conrelid = 'subscription_audit'::regclass
                  AND pg_get_constraintdef(oid) NOT LIKE '%EXPIRED%') THEN
        ALTER TABLE subscription_audit DROP CONSTRAINT ck_subaudit_action;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                    WHERE conname = 'ck_subaudit_action' AND conrelid = 'subscription_audit'::regclass) THEN
        ALTER TABLE subscription_audit ADD CONSTRAINT ck_subaudit_action
            CHECK (action IN ('REQUEST_APPROVED','ACTIVATE','EXTEND','DEACTIVATE','CODE_REDEEMED','PLAN_CHANGED','EXPIRED'));
    END IF;
    -- A Hibernate-generated enum CHECK (ddl-auto=update) would reject EXPIRED; ck_subaudit_action replaces it.
    ALTER TABLE subscription_audit DROP CONSTRAINT IF EXISTS subscription_audit_action_check;
END $$;

CREATE INDEX IF NOT EXISTS idx_users_pro_expiry ON users (subscription_expires_at)
    WHERE subscription_plan IS NOT NULL AND subscription_expires_at IS NOT NULL;
