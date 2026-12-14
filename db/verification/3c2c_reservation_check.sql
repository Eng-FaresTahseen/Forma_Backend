-- 3C-2C reservation check. LOCAL THROW-AWAY PostgreSQL ONLY (never Supabase/production). NOT RUN by Claude (no PostgreSQL in the sandbox).
-- Run from the repository root:   createdb forma_3c2c && psql -v ON_ERROR_STOP=1 forma_3c2c -f db/verification/3c2c_reservation_check.sql
-- Applies migrations 001, 010, 011, 015, 016 (016 TWICE) on a stub `users`, then executes the EXACT reservation statements
-- (generated from the SQL constants of AiUsageLedgerRepository / AiQuotaReservationRepository, parameters replaced by literals;
-- regenerate if the Java SQL changes) and RAISEs EXCEPTION on any failed expectation. Last line printed: 3C2C CHECK PASSED.
-- True parallel sessions are NOT covered here: see the two-session steps in docs/LOCAL_VERIFICATION_CHECKLIST_3C2C.md.

CREATE TABLE users (id uuid PRIMARY KEY, email varchar(255));
\i db/migrations/001_ai_usage_event.sql
\i db/migrations/010_ai_usage_attempt_tokens.sql
\i db/migrations/011_ai_cost_accounting.sql
\i db/migrations/015_ai_usage_ledger.sql
\i db/migrations/016_ai_quota_reservation.sql
\i db/migrations/016_ai_quota_reservation.sql

INSERT INTO users VALUES ('00000000-0000-0000-0000-00000000000a','a@x'), ('00000000-0000-0000-0000-00000000000b','b@x');
-- Settled usage already in the ledger: 1000 tokens, USD 0.005. Entitlement limits used below: 5000 tokens, USD 0.02.
INSERT INTO ai_usage_ledger (id,user_id,period_start,period_end,total_tokens,provider_cost_usd,created_at,updated_at) VALUES
 ('a0000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','2026-12-01 00:00+00','2027-01-01 00:00+00',1000,0.005,now(),now()),
 ('b0000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000b','2026-12-01 00:00+00','2027-01-01 00:00+00',1000,0.005,now(),now());

DO $$ DECLARE n int; BEGIN
  -- token capacity: 1000 used + 2000 + 2000 = 5000 fits exactly; the third (7000) is refused and changes nothing
  update ai_usage_ledger set pending_tokens = pending_tokens + 2000, pending_cost_usd = pending_cost_usd + 0.002, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 2000 <= 5000 and provider_cost_usd + pending_cost_usd + 0.002 <= 0.02; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'reserve 1: expected 1 row(s), got %', n; END IF;
  insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'a0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 2000, 0.002, 'RESERVED', cast('k1' as varchar), now(), now() + interval '5 minutes') on conflict (user_id, idempotency_key) do nothing; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'insert R1: expected 1 row(s), got %', n; END IF;
  update ai_usage_ledger set pending_tokens = pending_tokens + 2000, pending_cost_usd = pending_cost_usd + 0.002, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 2000 <= 5000 and provider_cost_usd + pending_cost_usd + 0.002 <= 0.02; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'reserve 2: expected 1 row(s), got %', n; END IF;
  insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-00000000000a', 'a0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 2000, 0.002, 'RESERVED', cast('k2' as varchar), now(), now() + interval '5 minutes') on conflict (user_id, idempotency_key) do nothing; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'insert R2: expected 1 row(s), got %', n; END IF;
  update ai_usage_ledger set pending_tokens = pending_tokens + 1, pending_cost_usd = pending_cost_usd + 0.001, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 1 <= 5000 and provider_cost_usd + pending_cost_usd + 0.001 <= 0.02; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'token capacity exhausted: refused: expected 0 row(s), got %', n; END IF;
  IF (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001') <> '4000/0.0040000000' THEN RAISE EXCEPTION 'after 2 reservations: pending is %', (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001'); END IF;
  -- cost capacity (user B): 0.005 used + 0.010 fits (0.015), another 0.010 (0.025 > 0.02) is refused although tokens fit
  update ai_usage_ledger set pending_tokens = pending_tokens + 10, pending_cost_usd = pending_cost_usd + 0.01, updated_at = now() where id = 'b0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 10 <= 5000 and provider_cost_usd + pending_cost_usd + 0.01 <= 0.02; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'B cost 1: expected 1 row(s), got %', n; END IF;
  update ai_usage_ledger set pending_tokens = pending_tokens + 10, pending_cost_usd = pending_cost_usd + 0.01, updated_at = now() where id = 'b0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 10 <= 5000 and provider_cost_usd + pending_cost_usd + 0.01 <= 0.02; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'B cost exhausted: refused: expected 0 row(s), got %', n; END IF;
  IF (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'b0000000-0000-0000-0000-000000000001') <> '10/0.0100000000' THEN RAISE EXCEPTION 'B pending unchanged by the refusal: pending is %', (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'b0000000-0000-0000-0000-000000000001'); END IF;
END $$;

DO $$ DECLARE n int; BEGIN
  -- idempotency key: the same (user, key) inserts once; NULL keys never conflict; the same key for ANOTHER user is fine
  insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-00000000000a', 'a0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 2000, 0.002, 'RESERVED', cast('k1' as varchar), now(), now() + interval '5 minutes') on conflict (user_id, idempotency_key) do nothing; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'duplicate key is a no-op: expected 0 row(s), got %', n; END IF;
  insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-0000000000f1', '00000000-0000-0000-0000-00000000000a', 'a0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 1, 0.001, 'RESERVED', cast('k1' as varchar), now(), now() + interval '5 minutes') on conflict (user_id, idempotency_key) do nothing; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'same key, other id: no-op: expected 0 row(s), got %', n; END IF;
  insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-0000000000f2', '00000000-0000-0000-0000-00000000000b', 'b0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 1, 0.001, 'RESERVED', cast('k1' as varchar), now(), now() + interval '5 minutes') on conflict (user_id, idempotency_key) do nothing; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'same key for another user: expected 1 row(s), got %', n; END IF;
  IF (SELECT count(*) FROM ai_quota_reservation WHERE user_id = '00000000-0000-0000-0000-00000000000a' AND idempotency_key = 'k1') <> 1 THEN RAISE EXCEPTION 'duplicate reservation'; END IF;
  DELETE FROM ai_quota_reservation WHERE id = 'c0000000-0000-0000-0000-0000000000f2';

  -- release: the owner releases once; the repeat and a foreign user release nothing
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000001' and user_id = '00000000-0000-0000-0000-00000000000b' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'foreign user cannot release: expected 0 row(s), got %', n; END IF;
  IF (SELECT status FROM ai_quota_reservation WHERE id = 'c0000000-0000-0000-0000-000000000001') <> 'RESERVED' THEN RAISE EXCEPTION 'foreign release changed state'; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000001' and user_id = '00000000-0000-0000-0000-00000000000a' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'owner release: expected 1 row(s), got %', n; END IF;
  update ai_usage_ledger set pending_tokens = pending_tokens - 2000, pending_cost_usd = pending_cost_usd - 0.002, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'give pending back (only after the gate returned 1): expected 1 row(s), got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000001' and user_id = '00000000-0000-0000-0000-00000000000a' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'repeat release is a no-op: expected 0 row(s), got %', n; END IF;
  IF (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001') <> '2000/0.0020000000' THEN RAISE EXCEPTION 'pending given back exactly once: pending is %', (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001'); END IF;

  -- expiry: not expired yet -> nothing; expired -> released once; a second pass releases nothing
  update ai_usage_ledger set pending_tokens = pending_tokens + 1000, pending_cost_usd = pending_cost_usd + 0.001, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001' and total_tokens + pending_tokens + 1000 <= 5000 and provider_cost_usd + pending_cost_usd + 0.001 <= 0.02; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'reserve 3: expected 1 row(s), got %', n; END IF;
  insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-00000000000a', 'a0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 1000, 0.001, 'RESERVED', cast('k3' as varchar), now(), now() + interval '1 second') on conflict (user_id, idempotency_key) do nothing; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'insert R3: expected 1 row(s), got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000003' and status = 'RESERVED' and expires_at <= now() - interval '1 day'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'not expired: untouched: expected 0 row(s), got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000003' and status = 'RESERVED' and expires_at <= now() + interval '1 day'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'expired: released: expected 1 row(s), got %', n; END IF;
  update ai_usage_ledger set pending_tokens = pending_tokens - 1000, pending_cost_usd = pending_cost_usd - 0.001, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'give expired pending back: expected 1 row(s), got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000003' and status = 'RESERVED' and expires_at <= now() + interval '1 day'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'expired reservation is not released twice: expected 0 row(s), got %', n; END IF;
  IF (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001') <> '2000/0.0020000000' THEN RAISE EXCEPTION 'pending after expiry: pending is %', (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001'); END IF;

  -- a SETTLED reservation is never released or expired
  UPDATE ai_quota_reservation SET status = 'SETTLED', closed_at = now() WHERE id = 'c0000000-0000-0000-0000-000000000002';
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000002' and user_id = '00000000-0000-0000-0000-00000000000a' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'settled cannot be released: expected 0 row(s), got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000002' and status = 'RESERVED' and expires_at <= now() + interval '1 day'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'settled cannot expire: expected 0 row(s), got %', n; END IF;
END $$;

-- pending can never go negative: the CHECK rejects an over-release
DO $$ BEGIN
  BEGIN
    update ai_usage_ledger set pending_tokens = pending_tokens - 999999, pending_cost_usd = pending_cost_usd - 0.5, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001';
    RAISE EXCEPTION 'negative pending was accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
END $$;

-- failed reservation = nothing left behind: insert, then roll back
BEGIN;
insert into ai_quota_reservation (id, user_id, ledger_id, feature, reserved_tokens, reserved_cost_usd, status, idempotency_key, created_at, expires_at) values ('c0000000-0000-0000-0000-0000000000e1', '00000000-0000-0000-0000-00000000000a', 'a0000000-0000-0000-0000-000000000001', 'COACH_CHAT', 1, 0.001, 'RESERVED', cast('rb' as varchar), now(), now() + interval '5 minutes') on conflict (user_id, idempotency_key) do nothing;
ROLLBACK;
DO $$ BEGIN
  IF EXISTS (SELECT 1 FROM ai_quota_reservation WHERE idempotency_key = 'rb') THEN RAISE EXCEPTION 'rollback left a reservation'; END IF;
  IF (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001') <> '2000/0.0020000000' THEN RAISE EXCEPTION 'rollback left pending changed: pending is %', (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001'); END IF;
END $$;

-- table-level guards
DO $$ BEGIN
  BEGIN
    INSERT INTO ai_quota_reservation (id,user_id,ledger_id,feature,reserved_tokens,reserved_cost_usd,status,created_at,expires_at)
    VALUES (gen_random_uuid(),'00000000-0000-0000-0000-00000000000a','a0000000-0000-0000-0000-000000000001','COACH_CHAT',0,0.001,'RESERVED',now(),now()+interval '1 minute');
    RAISE EXCEPTION 'zero-token reservation accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    INSERT INTO ai_quota_reservation (id,user_id,ledger_id,feature,reserved_tokens,reserved_cost_usd,status,created_at,expires_at)
    VALUES (gen_random_uuid(),'00000000-0000-0000-0000-00000000000a','a0000000-0000-0000-0000-000000000001','COACH_CHAT',1,0,'RESERVED',now(),now()+interval '1 minute');
    RAISE EXCEPTION 'zero-cost reservation accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    INSERT INTO ai_quota_reservation (id,user_id,ledger_id,feature,reserved_tokens,reserved_cost_usd,status,created_at,expires_at)
    VALUES (gen_random_uuid(),'00000000-0000-0000-0000-00000000000a','a0000000-0000-0000-0000-000000000001','COACH_CHAT',1,0.001,'BOGUS',now(),now()+interval '1 minute');
    RAISE EXCEPTION 'bad status accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
END $$;

SELECT '3C2C CHECK PASSED' AS result;
