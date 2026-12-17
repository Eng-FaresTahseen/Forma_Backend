-- 026: enforce MAX as an active, administrator-assigned internal tier.
-- MAX remains usable by accounts whose effective subscription_plan is MAX,
-- but it is never listed publicly and can never be purchased.
-- Existing MAX subscription records and term/audit snapshots are not modified.

BEGIN;

INSERT INTO plan_catalogue (code, display_name, description, active, public_visible, purchasable, display_order,
                            currency, monthly_price, annual_price, created_at, updated_at)
VALUES ('MAX', 'Forma Max', 'Internal top tier with higher AI limits. Assigned by administrators only; not for sale.',
        true, false, false, 30, 'EGP', 0.00, 0.00, now(), now())
ON CONFLICT (code) DO UPDATE
   SET display_name   = 'Forma Max',
       description    = 'Internal top tier with higher AI limits. Assigned by administrators only; not for sale.',
       active         = true,
       public_visible = false,
       purchasable    = false,
       currency       = 'EGP',
       monthly_price  = 0.00,
       annual_price   = 0.00,
       updated_at     = now();

-- Create a default entitlement only if one is absent. For an existing MAX row,
-- enable its feature flags but preserve administrator-configured token/budget limits.
INSERT INTO plan_ai_entitlement (plan_code, enabled, monthly_total_tokens, monthly_input_tokens, monthly_output_tokens,
        monthly_cost_budget_usd, coach_access, workout_plan_access, nutrition_plan_access, food_image_access,
        created_at, updated_at)
VALUES ('MAX', true, 1200000, NULL, NULL, 1.0500, 'ENABLED', 'ENABLED', 'ENABLED', 'ENABLED', now(), now())
ON CONFLICT (plan_code) DO UPDATE
   SET enabled                 = true,
       coach_access            = 'ENABLED',
       workout_plan_access     = 'ENABLED',
       nutrition_plan_access   = 'ENABLED',
       food_image_access       = 'ENABLED',
       updated_at              = now();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM plan_catalogue WHERE code = 'MAX' AND (NOT active OR public_visible OR purchasable)) THEN
        RAISE EXCEPTION 'MAX must be active, hidden and not purchasable';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM plan_ai_entitlement WHERE plan_code = 'MAX' AND enabled) THEN
        RAISE EXCEPTION 'MAX must have an enabled AI entitlement';
    END IF;
END $$;

COMMIT;
