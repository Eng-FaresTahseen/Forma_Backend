-- Milestone 3C-2A: configurable AI entitlements per plan. Forward-only, idempotent, one transaction.
-- Mirrors entity/subscription/PlanAiEntitlement. Does NOT touch users, subscriptions, expiries, plan_catalogue rows,
-- plan_entitlement (3C-1 key/value table, still unused) or any usage table. No enforcement reads this yet.
-- Provisional launch defaults, NOT verified against provider prices or usage data: review before relying on them.
-- Insert-if-missing: re-running never overwrites values edited later. MAX gets no row (inactive, no entitlements).
-- Feature access levels: DISABLED (no access) | LIMITED (only inside the feature's existing quota) | ENABLED (permitted;
-- existing quotas and the monthly allowances still apply - ENABLED never means unlimited).
-- Never run against production without a backup/snapshot.

BEGIN;

CREATE TABLE IF NOT EXISTS plan_ai_entitlement (
    plan_code               varchar(16)   PRIMARY KEY,
    enabled                 boolean       NOT NULL,
    monthly_total_tokens    bigint        NOT NULL,
    monthly_input_tokens    bigint,
    monthly_output_tokens   bigint,
    monthly_cost_budget_usd numeric(12,4) NOT NULL,
    coach_access            varchar(16)   NOT NULL,
    workout_plan_access     varchar(16)   NOT NULL,
    nutrition_plan_access   varchar(16)   NOT NULL,
    food_image_access       varchar(16)   NOT NULL,
    created_at              timestamptz   NOT NULL,
    updated_at              timestamptz   NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_plan_ai_entitlement_plan') THEN
        ALTER TABLE plan_ai_entitlement ADD CONSTRAINT fk_plan_ai_entitlement_plan
            FOREIGN KEY (plan_code) REFERENCES plan_catalogue (code) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_ai_ent_tokens') THEN
        ALTER TABLE plan_ai_entitlement ADD CONSTRAINT ck_plan_ai_ent_tokens CHECK (
            monthly_total_tokens >= 0
            AND (monthly_input_tokens  IS NULL OR (monthly_input_tokens  >= 0 AND monthly_input_tokens  <= monthly_total_tokens))
            AND (monthly_output_tokens IS NULL OR (monthly_output_tokens >= 0 AND monthly_output_tokens <= monthly_total_tokens)));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_ai_ent_budget') THEN
        ALTER TABLE plan_ai_entitlement ADD CONSTRAINT ck_plan_ai_ent_budget CHECK (monthly_cost_budget_usd >= 0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_plan_ai_ent_access') THEN
        ALTER TABLE plan_ai_entitlement ADD CONSTRAINT ck_plan_ai_ent_access CHECK (
            coach_access          IN ('DISABLED','LIMITED','ENABLED')
        AND workout_plan_access   IN ('DISABLED','LIMITED','ENABLED')
        AND nutrition_plan_access IN ('DISABLED','LIMITED','ENABLED')
        AND food_image_access     IN ('DISABLED','LIMITED','ENABLED'));
    END IF;
END $$;

-- FREE: 60,000 tokens, USD 0.02; coach enabled; workout/nutrition/food-image limited by their existing quotas.
-- PRO: 400,000 tokens, USD 0.35; coach/workout/nutrition enabled; food image stays quota-limited (existing higher allowance).
INSERT INTO plan_ai_entitlement (plan_code, enabled, monthly_total_tokens, monthly_input_tokens, monthly_output_tokens,
        monthly_cost_budget_usd, coach_access, workout_plan_access, nutrition_plan_access, food_image_access,
        created_at, updated_at)
SELECT c.code, true, v.tokens, NULL, NULL, v.budget, v.coach, v.workout, v.nutrition, v.image, now(), now()
FROM plan_catalogue c
JOIN (VALUES
    ('FREE',  60000::bigint, 0.0200::numeric, 'ENABLED', 'LIMITED', 'LIMITED', 'LIMITED'),
    ('PRO',  400000::bigint, 0.3500::numeric, 'ENABLED', 'ENABLED', 'ENABLED', 'LIMITED')
) AS v(code, tokens, budget, coach, workout, nutrition, image) ON v.code = c.code
ON CONFLICT (plan_code) DO NOTHING;

COMMIT;
