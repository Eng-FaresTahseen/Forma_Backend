\set ON_ERROR_STOP 1
PREPARE ensure_row AS
 INSERT INTO ai_spend_period (scope, period_type, period_start, reserved_usd, settled_usd, overrun_usd, unknown_cost_count, denied_count, warn_level, updated_at)
 VALUES ($1, $2, $3, 0, 0, 0, 0, 0, 0, $4) ON CONFLICT (scope, period_type, period_start) DO NOTHING;
PREPARE reserve_row AS
 UPDATE ai_spend_period SET reserved_usd = reserved_usd + $1, updated_at = $2
 WHERE scope = $3 AND period_type = $4 AND period_start = $5 AND reserved_usd + settled_usd + $1 <= $6
 RETURNING reserved_usd, settled_usd, warn_level;
PREPARE reserve_row_noceil AS
 UPDATE ai_spend_period SET reserved_usd = reserved_usd + $1, updated_at = $2
 WHERE scope = $3 AND period_type = $4 AND period_start = $5 RETURNING reserved_usd, settled_usd, warn_level;
PREPARE ins_res AS
 INSERT INTO ai_spend_reservation (id, operation_id, attempt_seq, provider, model, status, reserved_usd, unknown_cost, daily_start, monthly_start, created_at, expires_at)
 VALUES ($1, $2, $3, $4, $5, 'RESERVED', $6, FALSE, $7, $8, $9, $10) ON CONFLICT (operation_id, attempt_seq) DO NOTHING;
PREPARE close_res AS
 UPDATE ai_spend_reservation SET status = $1, actual_usd = $2, overrun_usd = GREATEST($2 - reserved_usd, 0), unknown_cost = $3, resolution = $4, settled_at = $5
 WHERE id = $6 AND status = 'RESERVED' RETURNING reserved_usd, overrun_usd, provider, daily_start, monthly_start;
PREPARE settle_row AS
 UPDATE ai_spend_period SET reserved_usd = GREATEST(reserved_usd - $1, 0), settled_usd = settled_usd + $2, overrun_usd = overrun_usd + $3,
   unknown_cost_count = unknown_cost_count + $4, updated_at = $5
 WHERE scope = $6 AND period_type = $7 AND period_start = $8 RETURNING reserved_usd, settled_usd, warn_level;
PREPARE raise_level AS
 UPDATE ai_spend_period SET warn_level = $1, first_hard_stop_at = CASE WHEN $1 >= 100 THEN COALESCE(first_hard_stop_at, $2) ELSE first_hard_stop_at END
 WHERE scope = $3 AND period_type = $4 AND period_start = $5 AND warn_level < $1;
PREPARE unreserved AS
 INSERT INTO ai_spend_reservation (id, operation_id, attempt_seq, provider, model, status, reserved_usd, actual_usd, overrun_usd, unknown_cost, resolution, daily_start, monthly_start, created_at, expires_at, settled_at)
 VALUES ($1, $2, $3, $4, $5, 'SETTLED', 0, $6, $6, FALSE, 'UNRESERVED', $7, $8, $9, $9, $9) ON CONFLICT (operation_id, attempt_seq) DO NOTHING;
PREPARE denial AS
 INSERT INTO ai_spend_period (scope, period_type, period_start, reserved_usd, settled_usd, overrun_usd, unknown_cost_count, denied_count, warn_level, updated_at)
 VALUES ($1, $2, $3, 0, 0, 0, 0, 1, 0, $4) ON CONFLICT (scope, period_type, period_start) DO UPDATE SET denied_count = ai_spend_period.denied_count + 1, updated_at = $4;
PREPARE expired AS
 SELECT id, operation_id, attempt_seq, provider, model, reserved_usd FROM ai_spend_reservation WHERE status = 'RESERVED' AND expires_at < $1 ORDER BY expires_at LIMIT $2;

\set rid '''aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'''
-- functional pass: reserve 0.04 under ceiling 0.05, second 0.04 must return 0 rows, settle idempotent
BEGIN;
EXECUTE ensure_row('GEMINI','DAILY','2026-12-13', now());
EXECUTE ensure_row('ALL','DAILY','2026-12-13', now());
EXECUTE ins_res('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', '11111111-1111-1111-1111-111111111111', 1, 'GEMINI', 'm', 0.04, '2026-12-13','2026-12-01', now(), now() + interval '2 min');
EXECUTE reserve_row(0.04, now(), 'GEMINI','DAILY','2026-12-13', 0.05);
EXECUTE reserve_row(0.04, now(), 'ALL','DAILY','2026-12-13', 0.05);
COMMIT;
EXECUTE reserve_row(0.04, now(), 'ALL','DAILY','2026-12-13', 0.05);   -- expect 0 rows
EXECUTE reserve_row_noceil(0.0, now(), 'ALL','DAILY','2026-12-13');
BEGIN;
EXECUTE close_res('SETTLED', 0.06, false, 'SETTLED', now(), 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa');
EXECUTE settle_row(0.04, 0.06, 0.02, 0, now(), 'ALL','DAILY','2026-12-13');
EXECUTE raise_level(100, now(), 'ALL','DAILY','2026-12-13');
COMMIT;
EXECUTE close_res('SETTLED', 0.06, false, 'SETTLED', now(), 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'); -- expect 0 rows (exactly once)
EXECUTE raise_level(100, now(), 'ALL','DAILY','2026-12-13');  -- UPDATE 0: crossing reported once
EXECUTE unreserved(gen_random_uuid(), '22222222-2222-2222-2222-222222222222', 1, 'OPENROUTER','free', 0.003, '2026-12-13','2026-12-01', now());
EXECUTE unreserved(gen_random_uuid(), '22222222-2222-2222-2222-222222222222', 1, 'OPENROUTER','free', 0.003, '2026-12-13','2026-12-01', now()); -- INSERT 0 0
EXECUTE denial('ALL','DAILY','2026-12-13', now());
EXECUTE expired(now() + interval '1 hour', 10);
SELECT scope, reserved_usd, settled_usd, overrun_usd, denied_count, warn_level, first_hard_stop_at IS NOT NULL AS hard FROM ai_spend_period ORDER BY scope;
