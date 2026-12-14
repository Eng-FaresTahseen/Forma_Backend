-- Milestone 3C-1: configurable plan catalogue + PREMIUM -> PRO rename. Idempotent (safe to run twice), one transaction.
-- Mirrors entity/subscription/PlanDefinition and PlanEntitlement. NEVER run against production without a backup/snapshot.
--
-- What it changes
--   1. Creates plan_catalogue (FREE, PRO, MAX) and plan_entitlement (empty schema for 3C-2/3C-3).
--   2. users.subscription_plan: 'PREMIUM' -> 'PRO' (ONLY that column; subscription_expires_at is not touched).
--   3. subscription_request.requested_plan: 'PREMIUM' -> 'PRO' (status, timestamps, granted_until untouched);
--      default becomes 'PRO'; ck_subreq_plan now accepts PRO and the legacy PREMIUM (rolling deploys / old code).
-- What it deliberately does NOT change
--   * subscription_audit (append-only history): old rows keep the text 'PREMIUM'; readers map it to PRO.
--   * ai_usage_event, ai_job, coach_usage, image_usage, pro_redemption_code, app tables: untouched.
-- Deploy order: deploy the 3C-1 code FIRST (it reads PRO and legacy PREMIUM), then run this script immediately.
-- The script aborts (and rolls back) if the active/expired Pro population or any expiry differs after the rename.

BEGIN;

-- ---------------------------------------------------------------- catalogue
CREATE TABLE IF NOT EXISTS plan_catalogue (
    code           varchar(16)    PRIMARY KEY,
    display_name   varchar(80)    NOT NULL,
    description    varchar(500),
    active         boolean        NOT NULL,
    public_visible boolean        NOT NULL,
    purchasable    boolean        NOT NULL,
    display_order  integer        NOT NULL,
    currency       varchar(3)     NOT NULL,
    monthly_price  numeric(12,2),
    annual_price   numeric(12,2),
    created_at     timestamptz    NOT NULL,
    updated_at     timestamptz    NOT NULL
);

CREATE TABLE IF NOT EXISTS plan_entitlement (
    id                uuid         PRIMARY KEY,
    plan_code         varchar(16)  NOT NULL,
    entitlement_key   varchar(64)  NOT NULL,
    entitlement_value varchar(255) NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_catalogue_code') THEN
        ALTER TABLE plan_catalogue ADD CONSTRAINT ck_plan_catalogue_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,15}$');
    END IF;
    -- An inactive (e.g. reserved MAX) plan can never be shown publicly or bought.
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_catalogue_inactive_hidden') THEN
        ALTER TABLE plan_catalogue ADD CONSTRAINT ck_plan_catalogue_inactive_hidden
            CHECK (active OR (NOT public_visible AND NOT purchasable));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_catalogue_prices') THEN
        ALTER TABLE plan_catalogue ADD CONSTRAINT ck_plan_catalogue_prices
            CHECK ((monthly_price IS NULL OR monthly_price >= 0) AND (annual_price IS NULL OR annual_price >= 0));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_catalogue_currency') THEN
        ALTER TABLE plan_catalogue ADD CONSTRAINT ck_plan_catalogue_currency CHECK (currency ~ '^[A-Z]{3}$');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_plan_entitlement_key') THEN
        ALTER TABLE plan_entitlement ADD CONSTRAINT uk_plan_entitlement_key UNIQUE (plan_code, entitlement_key);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_plan_entitlement_plan') THEN
        ALTER TABLE plan_entitlement ADD CONSTRAINT fk_plan_entitlement_plan
            FOREIGN KEY (plan_code) REFERENCES plan_catalogue (code) ON DELETE CASCADE;
    END IF;
END $$;

-- Initial records. Insert-if-missing: re-running never overwrites a price or flag edited later.
-- Provisional prices: monthly EGP 149, annual EGP 1,490 (= 10 x monthly, about two months free). MAX is reserved.
INSERT INTO plan_catalogue (code, display_name, description, active, public_visible, purchasable, display_order,
                            currency, monthly_price, annual_price, created_at, updated_at)
VALUES
 ('FREE', 'Forma Free', 'The free Forma plan.',                                               true,  true,  false, 10, 'EGP',    0.00,    0.00, now(), now()),
 ('PRO',  'Forma Pro',  'Forma Pro: higher AI coach limits and food-photo analysis.',          true,  true,  true,  20, 'EGP',  149.00, 1490.00, now(), now()),
 ('MAX',  'Forma Max',  'Reserved for a future top tier. Not available yet.',                  false, false, false, 30, 'EGP',    NULL,    NULL, now(), now())
ON CONFLICT (code) DO NOTHING;

-- ---------------------------------------------------------------- PREMIUM -> PRO
-- Widen the request CHECK first so the UPDATE below (and old code during a rolling deploy) is accepted.
ALTER TABLE subscription_request DROP CONSTRAINT IF EXISTS ck_subreq_plan;
ALTER TABLE subscription_request ADD CONSTRAINT ck_subreq_plan CHECK (requested_plan IN ('PRO','PREMIUM'));
ALTER TABLE subscription_request ALTER COLUMN requested_plan SET DEFAULT 'PRO';

DO $$
DECLARE
    before_fp text;
    after_fp  text;
    leftover  bigint;
BEGIN
    -- Fingerprint of every Pro-class user: identity + expiry (NULL = no expiry) + whether it is active right now.
    SELECT coalesce(md5(string_agg(id::text || '|' || coalesce(subscription_expires_at::text, 'none'), ',' ORDER BY id)), 'empty')
      INTO before_fp
      FROM users WHERE upper(subscription_plan) IN ('PREMIUM', 'PRO');

    UPDATE users SET subscription_plan = 'PRO' WHERE upper(subscription_plan) = 'PREMIUM';
    UPDATE subscription_request SET requested_plan = 'PRO' WHERE upper(requested_plan) = 'PREMIUM';

    SELECT coalesce(md5(string_agg(id::text || '|' || coalesce(subscription_expires_at::text, 'none'), ',' ORDER BY id)), 'empty')
      INTO after_fp
      FROM users WHERE upper(subscription_plan) = 'PRO';

    SELECT count(*) INTO leftover FROM users WHERE upper(subscription_plan) = 'PREMIUM';

    IF leftover <> 0 OR before_fp IS DISTINCT FROM after_fp THEN
        RAISE EXCEPTION 'PREMIUM->PRO migration check failed (leftover=%, fingerprint before=% after=%): rolled back',
            leftover, before_fp, after_fp;
    END IF;
END $$;

COMMIT;
