-- Milestone 2C-4B: FAQ entries + one-time Forma Pro redemption codes + the new subscription audit action.
-- Idempotent (safe to run twice); mirrors entity/faq/FaqEntry and entity/subscription/RedemptionCode.
-- Hibernate ddl-auto=update can create the bare TABLES, but only this script adds the UNIQUE hash constraint,
-- foreign keys, CHECK constraints and indexes. Run it on every environment BEFORE the first redemption / FAQ use.
-- Migrations 001-007 are untouched. Latest migration before this one: 007_support_tickets.sql.

CREATE TABLE IF NOT EXISTS faq_entry (
    id             uuid PRIMARY KEY,
    question       varchar(300)  NOT NULL,
    answer         varchar(4000) NOT NULL,
    category       varchar(24)   NOT NULL,
    display_order  integer       NOT NULL DEFAULT 0,
    active         boolean       NOT NULL DEFAULT true,
    created_by     uuid,
    updated_by     uuid,
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL
);

-- Only the SHA-256 hash of the normalised code is stored (64 hex chars). The raw code is never persisted.
CREATE TABLE IF NOT EXISTS pro_redemption_code (
    id             uuid PRIMARY KEY,
    code_hash      varchar(64)  NOT NULL,
    label          varchar(120),
    duration_days  integer      NOT NULL,
    redeem_before  timestamptz,
    status         varchar(16)  NOT NULL DEFAULT 'ACTIVE',
    created_by     uuid,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,
    redeemed_by    uuid,
    redeemed_at    timestamptz,
    revoked_by     uuid,
    revoked_at     timestamptz
);

DO $$
BEGIN
    -- ---- FAQ ----
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_faq_category') THEN
        ALTER TABLE faq_entry ADD CONSTRAINT ck_faq_category
            CHECK (category IN ('GENERAL','ACCOUNT','SUBSCRIPTION','WORKOUT','NUTRITION','AI_COACH','PRIVACY','OTHER'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_faq_display_order') THEN
        ALTER TABLE faq_entry ADD CONSTRAINT ck_faq_display_order CHECK (display_order BETWEEN 0 AND 100000);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_faq_text') THEN
        ALTER TABLE faq_entry ADD CONSTRAINT ck_faq_text
            CHECK (length(btrim(question)) > 0 AND length(btrim(answer)) > 0);
    END IF;
    -- history survives deleting an admin account: SET NULL, never CASCADE
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_faq_created_by') THEN
        ALTER TABLE faq_entry ADD CONSTRAINT fk_faq_created_by
            FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_faq_updated_by') THEN
        ALTER TABLE faq_entry ADD CONSTRAINT fk_faq_updated_by
            FOREIGN KEY (updated_by) REFERENCES users (id) ON DELETE SET NULL;
    END IF;

    -- ---- redemption codes ----
    -- The one-time guarantee at database level: a hash can exist only once.
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_redcode_hash') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT uk_redcode_hash UNIQUE (code_hash);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_redcode_hash_len') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT ck_redcode_hash_len CHECK (length(code_hash) = 64);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_redcode_status') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT ck_redcode_status
            CHECK (status IN ('ACTIVE','REDEEMED','REVOKED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_redcode_duration') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT ck_redcode_duration CHECK (duration_days BETWEEN 1 AND 1095);
    END IF;
    -- State consistency: ACTIVE has neither timestamp; REDEEMED has only redeemed_at; REVOKED has only revoked_at.
    -- (redeemed_by / revoked_by may become NULL when that account is deleted, so they are not part of the check.)
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_redcode_state') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT ck_redcode_state CHECK (
               (status = 'ACTIVE'   AND redeemed_at IS NULL     AND revoked_at IS NULL)
            OR (status = 'REDEEMED' AND redeemed_at IS NOT NULL AND revoked_at IS NULL)
            OR (status = 'REVOKED'  AND revoked_at  IS NOT NULL AND redeemed_at IS NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_redcode_created_by') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT fk_redcode_created_by
            FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_redcode_redeemed_by') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT fk_redcode_redeemed_by
            FOREIGN KEY (redeemed_by) REFERENCES users (id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_redcode_revoked_by') THEN
        ALTER TABLE pro_redemption_code ADD CONSTRAINT fk_redcode_revoked_by
            FOREIGN KEY (revoked_by) REFERENCES users (id) ON DELETE SET NULL;
    END IF;

    -- ---- subscription_audit: allow the new action CODE_REDEEMED (006 created the CHECK with four values) ----
    -- Drop the 006 constraint only when it does not yet allow CODE_REDEEMED, then recreate it with all five values.
    IF EXISTS (SELECT 1 FROM pg_constraint
                WHERE conname = 'ck_subaudit_action'
                  AND conrelid = 'subscription_audit'::regclass
                  AND pg_get_constraintdef(oid) NOT LIKE '%CODE_REDEEMED%') THEN
        ALTER TABLE subscription_audit DROP CONSTRAINT ck_subaudit_action;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                    WHERE conname = 'ck_subaudit_action' AND conrelid = 'subscription_audit'::regclass) THEN
        ALTER TABLE subscription_audit ADD CONSTRAINT ck_subaudit_action
            CHECK (action IN ('REQUEST_APPROVED','ACTIVATE','EXTEND','DEACTIVATE','CODE_REDEEMED'));
    END IF;
    -- If Hibernate created subscription_audit itself (ddl-auto=update) before 006 ran, it may have added its own
    -- enum CHECK with the four old values; it would reject CODE_REDEEMED, so drop it (ck_subaudit_action replaces it).
    ALTER TABLE subscription_audit DROP CONSTRAINT IF EXISTS subscription_audit_action_check;
END $$;

-- FAQ: the user list reads ACTIVE rows ordered by (display_order, created_at, id); the admin list reads all rows
-- in the same order. The partial index serves the user query, the plain one the admin query.
CREATE INDEX IF NOT EXISTS idx_faq_active_order ON faq_entry (display_order, created_at, id) WHERE active;
CREATE INDEX IF NOT EXISTS idx_faq_order        ON faq_entry (display_order, created_at, id);
CREATE INDEX IF NOT EXISTS idx_faq_category     ON faq_entry (category, display_order);

-- Redemption codes: lookup by hash is the unique constraint's index. The admin list is "newest first", optionally
-- filtered by status (ACTIVE / EXPIRED both start from status = 'ACTIVE'; REDEEMED; REVOKED).
CREATE INDEX IF NOT EXISTS idx_redcode_created        ON pro_redemption_code (created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_redcode_status_created ON pro_redemption_code (status, created_at DESC, id DESC);
