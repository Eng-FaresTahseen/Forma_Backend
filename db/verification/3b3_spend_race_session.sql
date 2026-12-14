DO $$
DECLARE n int;
BEGIN
  INSERT INTO ai_spend_period (scope, period_type, period_start, reserved_usd, settled_usd, overrun_usd, unknown_cost_count, denied_count, warn_level, updated_at)
   VALUES ('GROQ','DAILY','2026-12-14',0,0,0,0,0,0,now()) ON CONFLICT DO NOTHING;
  INSERT INTO ai_spend_period (scope, period_type, period_start, reserved_usd, settled_usd, overrun_usd, unknown_cost_count, denied_count, warn_level, updated_at)
   VALUES ('ALL','DAILY','2026-12-14',0,0,0,0,0,0,now()) ON CONFLICT DO NOTHING;
  INSERT INTO ai_spend_reservation (id, operation_id, attempt_seq, provider, model, status, reserved_usd, unknown_cost, daily_start, monthly_start, created_at, expires_at)
   VALUES (gen_random_uuid(), gen_random_uuid(), 1, 'GROQ', 'm', 'RESERVED', 0.01, FALSE, '2026-12-14', '2026-12-01', now(), now() + interval '2 min');
  UPDATE ai_spend_period SET reserved_usd = reserved_usd + 0.01 WHERE scope='GROQ' AND period_type='DAILY' AND period_start='2026-12-14';
  UPDATE ai_spend_period SET reserved_usd = reserved_usd + 0.01
    WHERE scope='ALL' AND period_type='DAILY' AND period_start='2026-12-14' AND reserved_usd + settled_usd + 0.01 <= 0.10;
  GET DIAGNOSTICS n = ROW_COUNT;
  IF n = 0 THEN RAISE EXCEPTION 'DENIED'; END IF;
END $$;
