-- 3C-1 migration check. LOCAL THROW-AWAY PostgreSQL ONLY (never Supabase/production).
-- Run from the repository root:   createdb forma_3c1 && psql -v ON_ERROR_STOP=1 forma_3c1 -f db/verification/3c1_premium_to_pro_check.sql
-- It builds a stub `users` table (Hibernate normally creates it), applies migrations 005, 006, 008, seeds legacy
-- PREMIUM data, applies 013 TWICE, and RAISEs EXCEPTION on any failed expectation. Last line printed: 3C1 CHECK PASSED.

CREATE TABLE users (id uuid PRIMARY KEY, email varchar(255), subscription_plan varchar(16), subscription_expires_at timestamptz, created_at timestamptz DEFAULT now());
\i db/migrations/005_user_roles.sql
\i db/migrations/006_admin_subscriptions.sql
\i db/migrations/008_faq_and_redemption_codes.sql

-- Legacy data: active-with-expiry, active-no-expiry, expired, lower-case spelling, FREE (null), plus an admin on FREE.
INSERT INTO users (id, email, subscription_plan, subscription_expires_at, role) VALUES
 ('00000000-0000-0000-0000-000000000001', 'active@x',    'PREMIUM', now() + interval '40 days', 'USER'),
 ('00000000-0000-0000-0000-000000000002', 'noexp@x',     'PREMIUM', NULL,                       'USER'),
 ('00000000-0000-0000-0000-000000000003', 'expired@x',   'PREMIUM', now() - interval '3 days',  'USER'),
 ('00000000-0000-0000-0000-000000000004', 'lower@x',     'premium', now() + interval '5 days',  'USER'),
 ('00000000-0000-0000-0000-000000000005', 'free@x',      NULL,      NULL,                       'USER'),
 ('00000000-0000-0000-0000-000000000006', 'admin@x',     NULL,      NULL,                       'ADMIN');

INSERT INTO subscription_request (id, user_id, requested_plan, status, created_at, updated_at, reviewed_at, granted_until) VALUES
 ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', 'PREMIUM', 'APPROVED', now() - interval '20 days', now() - interval '19 days', now() - interval '19 days', now() + interval '40 days'),
 ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000005', 'PREMIUM', 'PENDING',  now() - interval '1 day',   now() - interval '1 day',  NULL, NULL);

INSERT INTO subscription_audit (id, user_id, actor_id, action, previous_plan, previous_expires_at, new_plan, new_expires_at, created_at) VALUES
 ('20000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000006', 'ACTIVATE', 'FREE', NULL, 'PREMIUM', now() + interval '40 days', now() - interval '19 days');

-- Snapshots of everything that must survive.
CREATE TEMP TABLE snap_users AS SELECT id, subscription_expires_at, role FROM users;
CREATE TEMP TABLE snap_req   AS SELECT id, user_id, status, created_at, updated_at, reviewed_at, granted_until FROM subscription_request;
CREATE TEMP TABLE snap_audit AS SELECT * FROM subscription_audit;

\i db/migrations/013_plan_catalogue_and_pro_rename.sql
\i db/migrations/013_plan_catalogue_and_pro_rename.sql

DO $$
DECLARE n bigint;
BEGIN
    -- plan values
    IF (SELECT count(*) FROM users WHERE upper(subscription_plan) = 'PREMIUM') <> 0 THEN RAISE EXCEPTION 'PREMIUM users remain'; END IF;
    IF (SELECT count(*) FROM users WHERE subscription_plan = 'PRO') <> 4 THEN RAISE EXCEPTION 'expected 4 PRO users'; END IF;
    IF (SELECT count(*) FROM users WHERE subscription_plan IS NULL) <> 2 THEN RAISE EXCEPTION 'FREE users changed'; END IF;
    -- expiry + role preserved exactly
    SELECT count(*) INTO n FROM users u JOIN snap_users s USING (id)
      WHERE u.subscription_expires_at IS DISTINCT FROM s.subscription_expires_at OR u.role IS DISTINCT FROM s.role;
    IF n <> 0 THEN RAISE EXCEPTION 'expiry or role changed for % users', n; END IF;
    -- ADMIN independent of plan: admin still ADMIN, still no plan
    IF (SELECT subscription_plan FROM users WHERE email = 'admin@x') IS NOT NULL THEN RAISE EXCEPTION 'admin got a plan'; END IF;
    IF (SELECT role FROM users WHERE email = 'admin@x') <> 'ADMIN' THEN RAISE EXCEPTION 'admin role changed'; END IF;
    -- no MAX assigned to anyone
    IF (SELECT count(*) FROM users WHERE subscription_plan = 'MAX') <> 0 THEN RAISE EXCEPTION 'MAX assigned'; END IF;
    -- requests: plan renamed, everything else identical (incl. updated_at)
    IF (SELECT count(*) FROM subscription_request WHERE requested_plan <> 'PRO') <> 0 THEN RAISE EXCEPTION 'request plan not migrated'; END IF;
    SELECT count(*) INTO n FROM subscription_request r JOIN snap_req s USING (id)
      WHERE (r.user_id, r.status, r.created_at, r.updated_at, r.reviewed_at, r.granted_until)
            IS DISTINCT FROM (s.user_id, s.status, s.created_at, s.updated_at, s.reviewed_at, s.granted_until);
    IF n <> 0 THEN RAISE EXCEPTION 'request history changed'; END IF;
    -- audit untouched, byte for byte
    IF (SELECT count(*) FROM subscription_audit) <> (SELECT count(*) FROM snap_audit)
       OR EXISTS (SELECT 1 FROM subscription_audit a FULL JOIN snap_audit s USING (id)
                  WHERE (a.user_id, a.actor_id, a.action, a.previous_plan, a.previous_expires_at, a.new_plan, a.new_expires_at, a.created_at)
                        IS DISTINCT FROM (s.user_id, s.actor_id, s.action, s.previous_plan, s.previous_expires_at, s.new_plan, s.new_expires_at, s.created_at))
    THEN RAISE EXCEPTION 'subscription_audit changed'; END IF;
    -- catalogue
    IF (SELECT count(*) FROM plan_catalogue) <> 3 THEN RAISE EXCEPTION 'catalogue must have exactly 3 rows (second run duplicated?)'; END IF;
    IF NOT EXISTS (SELECT 1 FROM plan_catalogue WHERE code='FREE' AND display_name='Forma Free' AND active) THEN RAISE EXCEPTION 'FREE row'; END IF;
    IF NOT EXISTS (SELECT 1 FROM plan_catalogue WHERE code='PRO' AND display_name='Forma Pro' AND active AND public_visible AND purchasable
                   AND currency='EGP' AND monthly_price=149 AND annual_price=1490) THEN RAISE EXCEPTION 'PRO row'; END IF;
    IF NOT EXISTS (SELECT 1 FROM plan_catalogue WHERE code='MAX' AND display_name='Forma Max' AND NOT active AND NOT public_visible AND NOT purchasable) THEN RAISE EXCEPTION 'MAX must be inactive/hidden/not purchasable'; END IF;
END $$;

-- Constraints really bite.
DO $$
BEGIN
    BEGIN UPDATE plan_catalogue SET purchasable = true WHERE code = 'MAX';
          RAISE EXCEPTION 'MAX was made purchasable while inactive'; EXCEPTION WHEN check_violation THEN NULL; END;
    BEGIN UPDATE plan_catalogue SET public_visible = true WHERE code = 'MAX';
          RAISE EXCEPTION 'MAX was made public while inactive'; EXCEPTION WHEN check_violation THEN NULL; END;
    BEGIN UPDATE plan_catalogue SET monthly_price = -1 WHERE code = 'PRO';
          RAISE EXCEPTION 'negative price accepted'; EXCEPTION WHEN check_violation THEN NULL; END;
    BEGIN INSERT INTO subscription_request (id, user_id, requested_plan, status, created_at, updated_at)
          VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000003', 'MAX', 'PENDING', now(), now());
          RAISE EXCEPTION 'request for MAX accepted'; EXCEPTION WHEN check_violation THEN NULL; END;
    -- the migration RAISE-and-rollback self check: a PREMIUM leftover cannot survive
END $$;

SELECT 'PRO users' AS what, count(*) FROM users WHERE subscription_plan = 'PRO'
UNION ALL SELECT 'catalogue rows', count(*) FROM plan_catalogue;
SELECT '3C1 CHECK PASSED' AS result;
