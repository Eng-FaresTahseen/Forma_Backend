-- 3C-2D settlement check. LOCAL THROW-AWAY PostgreSQL ONLY (never Supabase/production). NOT RUN by Claude (no PostgreSQL in the sandbox).
-- Run from the repository root:   createdb forma_3c2d && psql -v ON_ERROR_STOP=1 forma_3c2d -f db/verification/3c2d_settlement_check.sql
-- Applies migrations 001, 010, 011, 015, 016, 017 (017 TWICE) on a stub `users`, then runs the EXACT settle statement (the
-- SETTLE_SQL constant of AiQuotaReservationRepository, parameters replaced by literals; regenerate if the Java SQL changes).
-- Covers: gated RESERVED->SETTLED once, repeat/release/expiry after settle match 0 rows, one reservation per (user, operation),
-- pending never negative, overage columns. The ledger re-derivation from ai_usage_event is the 3C-2B statement (3c2b_ledger_check.sql).
-- True parallel sessions: see docs/LOCAL_VERIFICATION_CHECKLIST_3C2D.md. Last line printed: 3C2D CHECK PASSED.

CREATE TABLE users (id uuid PRIMARY KEY, email varchar(255));
\i db/migrations/001_ai_usage_event.sql
\i db/migrations/010_ai_usage_attempt_tokens.sql
\i db/migrations/011_ai_cost_accounting.sql
\i db/migrations/015_ai_usage_ledger.sql
\i db/migrations/016_ai_quota_reservation.sql
\i db/migrations/017_ai_quota_settlement.sql
\i db/migrations/017_ai_quota_settlement.sql

INSERT INTO users VALUES ('00000000-0000-0000-0000-00000000000a','a@x');
INSERT INTO ai_usage_ledger (id,user_id,period_start,period_end,pending_tokens,pending_cost_usd,created_at,updated_at) VALUES
 ('a0000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','2026-12-01 00:00+00','2027-01-01 00:00+00',3000,0.003,now(),now());
INSERT INTO ai_quota_reservation (id,user_id,ledger_id,feature,reserved_tokens,reserved_cost_usd,status,created_at,expires_at) VALUES
 ('c0000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','a0000000-0000-0000-0000-000000000001','COACH_CHAT',2000,0.002,'RESERVED',now(),now()+interval '5 minutes'),
 ('c0000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-00000000000a','a0000000-0000-0000-0000-000000000001','COACH_CHAT',1000,0.001,'RESERVED',now(),now()+interval '5 minutes');

DO $$ DECLARE n int; BEGIN
  -- settle R1 (actual 800 tokens / 0.0005 USD, op ...f1): exactly one row
  update ai_quota_reservation set status = 'SETTLED', closed_at = now(), operation_id = 'f0000000-0000-0000-0000-0000000000f1', outcome = 'SUCCESS', usage_accuracy = 'ACTUAL', cost_status = 'KNOWN', actual_input_tokens = 300, actual_output_tokens = 500, actual_total_tokens = 800, actual_cost_usd = 0.0005, token_delta = -1200, cost_delta_usd = -0.0015, released_tokens = 1200, released_cost_usd = 0.0015, overage_tokens = 0, overage_cost_usd = 0, provider_attempts = 1 where id = 'c0000000-0000-0000-0000-000000000001' and user_id = '00000000-0000-0000-0000-00000000000a' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'settle 1: expected 1 row, got %', n; END IF;
  -- second settle / release / expiry of the SAME reservation match 0 rows (status gate)
  update ai_quota_reservation set status = 'SETTLED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000001' and user_id = '00000000-0000-0000-0000-00000000000a' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'double settle: got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000001' and user_id = '00000000-0000-0000-0000-00000000000a' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'release after settle: got %', n; END IF;
  update ai_quota_reservation set status = 'RELEASED', closed_at = now() where id = 'c0000000-0000-0000-0000-000000000001' and status = 'RESERVED' and expires_at <= now() + interval '1 day'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 0 THEN RAISE EXCEPTION 'expire after settle: got %', n; END IF;
  -- pending given back exactly once: 3000/0.003 - 2000/0.002 = 1000/0.001
  update ai_usage_ledger set pending_tokens = pending_tokens - 2000, pending_cost_usd = pending_cost_usd - 0.002, updated_at = now() where id = 'a0000000-0000-0000-0000-000000000001'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'subtract: got %', n; END IF;
  IF (SELECT pending_tokens||'/'||pending_cost_usd FROM ai_usage_ledger WHERE id = 'a0000000-0000-0000-0000-000000000001') <> '1000/0.0010000000' THEN RAISE EXCEPTION 'pending after settle wrong'; END IF;

  -- the same logical operation cannot settle a second reservation: unique (user_id, operation_id)
  BEGIN
    update ai_quota_reservation set status = 'SETTLED', closed_at = now(), operation_id = 'f0000000-0000-0000-0000-0000000000f1', outcome = 'SUCCESS', usage_accuracy = 'UNKNOWN', cost_status = 'UNKNOWN', overage_tokens = 0, overage_cost_usd = 0 where id = 'c0000000-0000-0000-0000-000000000002' and status = 'RESERVED';
    RAISE EXCEPTION 'duplicate operation accepted';
  EXCEPTION WHEN unique_violation THEN NULL; END;
  IF (SELECT status FROM ai_quota_reservation WHERE id = 'c0000000-0000-0000-0000-000000000002') <> 'RESERVED' THEN RAISE EXCEPTION 'R2 not untouched'; END IF;

  -- unknown usage/cost are stored as NULL (never 0); overage is stored and never negative
  update ai_quota_reservation set status = 'SETTLED', closed_at = now(), operation_id = 'f0000000-0000-0000-0000-0000000000f2', outcome = 'FAILED_BILLABLE', usage_accuracy = 'UNKNOWN', cost_status = 'UNKNOWN', overage_tokens = 0, overage_cost_usd = 0 where id = 'c0000000-0000-0000-0000-000000000002' and status = 'RESERVED'; GET DIAGNOSTICS n = ROW_COUNT; IF n <> 1 THEN RAISE EXCEPTION 'settle 2: got %', n; END IF;
  IF (SELECT actual_total_tokens IS NULL AND actual_cost_usd IS NULL FROM ai_quota_reservation WHERE id = 'c0000000-0000-0000-0000-000000000002') IS NOT TRUE THEN RAISE EXCEPTION 'unknown became a value'; END IF;
  BEGIN
    update ai_quota_reservation set overage_tokens = -1 where id = 'c0000000-0000-0000-0000-000000000002';
    RAISE EXCEPTION 'negative overage accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;

  -- a second (wrong) give-back would drive pending below 0: the CHECK makes it fail loudly
  update ai_usage_ledger set pending_tokens = pending_tokens - 1000, pending_cost_usd = pending_cost_usd - 0.001 where id = 'a0000000-0000-0000-0000-000000000001'; -- R2 legitimately
  BEGIN
    update ai_usage_ledger set pending_tokens = pending_tokens - 1000 where id = 'a0000000-0000-0000-0000-000000000001';
    RAISE EXCEPTION 'negative pending accepted';
  EXCEPTION WHEN check_violation THEN NULL; END;
END $$;

SELECT '3C2D CHECK PASSED' AS result;
