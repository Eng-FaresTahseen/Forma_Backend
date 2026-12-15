-- 021: make the MAX plan a usable, INTERNALLY assignable tier. Forward-only, idempotent, one transaction. No users, terms,
-- audit rows, usage rows or other plans are touched; no data is deleted.
--
--   1. plan_catalogue MAX: reserved (inactive, no price) -> ACTIVE, still hidden (public_visible = false) and NOT purchasable,
--      price 0.00 (an internal testing tier: a term needs a price snapshot, nobody is ever charged). The UPDATE only fires while the row
--      is still in the untouched "reserved" state (inactive and unpriced), so a later manual edit of MAX is never overwritten
--      and re-running the script changes nothing.
--   2. plan_ai_entitlement MAX: insert-if-missing. Provisional initial values, NOT verified against provider prices or usage data:
--        monthly tokens   1,200,000   (3 x PRO's 400,000)
--        monthly budget   USD 1.05    (3 x PRO's 0.35: the same implied cost per token as PRO)
--        features         coach / workout plan / nutrition plan / food image all ENABLED
--      (ENABLED is never unlimited: the monthly allowances and the daily coach/image limits still apply.)
--      Per-request limits are not columns: they come from coach.max.* (max output tokens, history turns) and coach.image.max.daily.
--
-- Assigning MAX is an administrator action through the existing subscription API (source ADMIN, audited). Requests, redemption codes
-- and payments cannot grant it. Never run against production without a backup/snapshot.

BEGIN;

-- 1. catalogue -------------------------------------------------------------------------------------------------------
-- A database that never saw migration 013's MAX row still gets one (insert-if-missing).
INSERT INTO plan_catalogue (code, display_name, description, active, public_visible, purchasable, display_order,
                            currency, monthly_price, annual_price, created_at, updated_at)
VALUES ('MAX', 'Forma Max', 'Internal top tier with higher AI limits. Assigned by administrators only; not for sale.',
        true, false, false, 30, 'EGP', 0.00, 0.00, now(), now())
ON CONFLICT (code) DO NOTHING;

UPDATE plan_catalogue
   SET active         = true,
       public_visible = false,
       purchasable    = false,
       description    = 'Internal top tier with higher AI limits. Assigned by administrators only; not for sale.',
       monthly_price  = 0.00,
       annual_price   = 0.00,
       updated_at     = now()
 WHERE code = 'MAX'
   AND active = false
   AND monthly_price IS NULL
   AND annual_price IS NULL;

-- 2. entitlement -------------------------------------------------------------------------------------------------------
INSERT INTO plan_ai_entitlement (plan_code, enabled, monthly_total_tokens, monthly_input_tokens, monthly_output_tokens,
        monthly_cost_budget_usd, coach_access, workout_plan_access, nutrition_plan_access, food_image_access,
        created_at, updated_at)
SELECT c.code, true, 1200000, NULL, NULL, 1.0500, 'ENABLED', 'ENABLED', 'ENABLED', 'ENABLED', now(), now()
FROM plan_catalogue c
WHERE c.code = 'MAX'
ON CONFLICT (plan_code) DO NOTHING;

-- Safety check: whatever the state of the MAX row, it must never be public or purchasable. Aborts (and rolls back) otherwise.
DO $$
DECLARE bad bigint;
BEGIN
    SELECT count(*) INTO bad FROM plan_catalogue WHERE code = 'MAX' AND (public_visible OR purchasable);
    IF bad <> 0 THEN
        RAISE EXCEPTION 'MAX must stay hidden and not purchasable; found % offending row(s): rolled back', bad;
    END IF;
END $$;

COMMIT;
