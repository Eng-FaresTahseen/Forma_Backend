-- 025: Forma Pro monthly price becomes EGP 199. MAX remains internal and not purchasable.
-- Forward-only and idempotent; does not change annual price, active users, terms, or entitlements.

BEGIN;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM plan_catalogue WHERE code = 'PRO') THEN
        RAISE EXCEPTION 'PRO plan row is missing; apply the plan catalogue migration before 025';
    END IF;
    IF EXISTS (SELECT 1 FROM plan_catalogue WHERE code = 'MAX' AND (public_visible OR purchasable)) THEN
        RAISE EXCEPTION 'MAX must remain hidden and not purchasable; refusing to update plan pricing';
    END IF;
END $$;

UPDATE plan_catalogue
   SET currency = 'EGP',
       monthly_price = 199.00,
       updated_at = now()
 WHERE code = 'PRO'
   AND (currency <> 'EGP' OR monthly_price IS DISTINCT FROM 199.00);

COMMIT;
