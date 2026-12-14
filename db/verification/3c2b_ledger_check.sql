-- 3C-2B ledger check. LOCAL THROW-AWAY PostgreSQL ONLY (never Supabase/production). NOT RUN by Claude (no PostgreSQL in the build sandbox).
-- Run from the repository root:   createdb forma_3c2b && psql -v ON_ERROR_STOP=1 forma_3c2b -f db/verification/3c2b_ledger_check.sql
-- Builds a stub `users`, applies migrations 001, 010, 011, 015 (015 TWICE), seeds events, runs the ledger statements and
-- RAISEs EXCEPTION on any failed expectation. Last line printed: 3C2B CHECK PASSED.
-- The two aggregation statements below are GENERATED from UPSERT_HEAD/UPSERT_TAIL in AiUsageLedgerRepository.java
-- (:periodStart/:periodEnd/:userId replaced by psql variables). Regenerate if the Java SQL changes.

CREATE TABLE users (id uuid PRIMARY KEY, email varchar(255));
\i db/migrations/001_ai_usage_event.sql
\i db/migrations/010_ai_usage_attempt_tokens.sql
\i db/migrations/011_ai_cost_accounting.sql
\i db/migrations/015_ai_usage_ledger.sql
\i db/migrations/015_ai_usage_ledger.sql

INSERT INTO users VALUES ('00000000-0000-0000-0000-00000000000a','a@x'), ('00000000-0000-0000-0000-00000000000b','b@x');

-- helper: (user, op, attempt_seq, attempt_status, accuracy, in, out, total, cost_status, cost, created_at)
CREATE FUNCTION ev(u uuid, op uuid, seq int, st text, acc text, i int, o int, t int, cs text, c numeric, ts_ timestamptz)
RETURNS void LANGUAGE sql AS $$
  INSERT INTO ai_usage_event (id, user_id, plan, feature, provider, model, capability, success, input_tokens, output_tokens,
      latency_ms, created_at, operation_id, attempt_seq, attempt_status, usage_accuracy, total_tokens, cost_status, cost_usd)
  VALUES (gen_random_uuid(), u, 'FREE', 'COACH_CHAT', 'GEMINI', 'm', 'TEXT', st = 'SUCCESS', i, o, 1, ts_, op, seq, st, acc, t, cs, c) $$;

-- User A, December 2026 (UTC)
-- op1: failed attempt (billable 0.001) then retry/fallback SUCCESS (150 tokens, 0.002): user is charged ONCE.
SELECT ev('00000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000001',1,'FAILED',NULL,0,0,NULL,'CALCULATED',0.001,'2026-12-05 10:00+00');
SELECT ev('00000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000001',2,'SUCCESS','ACTUAL',100,50,150,'CALCULATED',0.002,'2026-12-05 10:00:01+00');
-- op2: success with ESTIMATED usage and UNKNOWN cost: counted as completed + unmetered, 0 tokens, unknown_cost 1, cost NOT zero-filled.
SELECT ev('00000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000002',1,'SUCCESS','ESTIMATED',10,10,20,'UNKNOWN',NULL,'2026-12-06 10:00+00');
-- op3: only a failed attempt, provider-reported cost 0.004: spend recognized, no completed operation.
SELECT ev('00000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000003',1,'FAILED',NULL,0,0,NULL,'PROVIDER_REPORTED',0.004,'2026-12-07 10:00+00');
-- excluded: legacy row without operation_id; system row without user; boundary rows just outside December.
INSERT INTO ai_usage_event (id,user_id,plan,feature,provider,model,capability,success,input_tokens,output_tokens,latency_ms,created_at)
VALUES (gen_random_uuid(),'00000000-0000-0000-0000-00000000000a','FREE','COACH_CHAT','GEMINI','m','TEXT',true,999,999,1,'2026-12-08 10:00+00');
SELECT ev(NULL,'10000000-0000-0000-0000-000000000009',1,'SUCCESS','ACTUAL',500,500,1000,'CALCULATED',1,'2026-12-09 10:00+00');
SELECT ev('00000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000004',1,'SUCCESS','ACTUAL',700,700,1400,'CALCULATED',7,'2026-11-30 23:59:59.999+00');
SELECT ev('00000000-0000-0000-0000-00000000000a','10000000-0000-0000-0000-000000000005',1,'SUCCESS','ACTUAL',800,800,1600,'CALCULATED',8,'2027-01-01 00:00:00+00');
-- User B: one clean operation.
SELECT ev('00000000-0000-0000-0000-00000000000b','20000000-0000-0000-0000-000000000001',1,'SUCCESS','ACTUAL',30,20,50,'CALCULATED',0.0005,'2026-12-10 10:00+00');

\set ps '2026-12-01 00:00:00+00'
\set pe '2027-01-01 00:00:00+00'
\set uid '00000000-0000-0000-0000-00000000000a'

-- empty-ledger creation is race-safe and unique
INSERT INTO ai_usage_ledger (id,user_id,period_start,period_end,created_at,updated_at)
VALUES (gen_random_uuid(),:'uid'::uuid,:'ps'::timestamptz,:'pe'::timestamptz,now(),now()) ON CONFLICT (user_id, period_start) DO NOTHING;
INSERT INTO ai_usage_ledger (id,user_id,period_start,period_end,created_at,updated_at)
VALUES (gen_random_uuid(),:'uid'::uuid,:'ps'::timestamptz,:'pe'::timestamptz,now(),now()) ON CONFLICT (user_id, period_start) DO NOTHING;
DO $$ BEGIN IF (SELECT count(*) FROM ai_usage_ledger) <> 1 THEN RAISE EXCEPTION 'duplicate ledger row'; END IF; END $$;
DO $$ BEGIN
  BEGIN
    INSERT INTO ai_usage_ledger (id,user_id,period_start,period_end,created_at,updated_at)
    VALUES (gen_random_uuid(),'00000000-0000-0000-0000-00000000000a','2026-12-01 00:00+00','2027-01-01 00:00+00',now(),now());
    RAISE EXCEPTION 'unique (user, period) not enforced';
  EXCEPTION WHEN unique_violation THEN NULL; END;
END $$;

-- refresh user A TWICE (idempotent: SET, not ADD)
            with ev as (
              select user_id, operation_id, attempt_seq, attempt_status, usage_accuracy,
                     input_tokens, output_tokens, total_tokens, cost_status, cost_usd
              from ai_usage_event
              where created_at >= :'ps'::timestamptz and created_at < :'pe'::timestamptz
                and user_id is not null and operation_id is not null
             and user_id = :'uid'::uuid 
            ),
            done as (
              select distinct on (user_id, operation_id)
                     user_id, usage_accuracy, input_tokens, output_tokens, total_tokens
              from ev where attempt_status = 'SUCCESS'
              order by user_id, operation_id, attempt_seq
            ),
            att as (
              select user_id, count(*) as attempts,
                     coalesce(sum(case when cost_status in ('PROVIDER_REPORTED','CALCULATED') then cost_usd end), 0) as cost,
                     sum(case when cost_status = 'UNKNOWN' then 1 else 0 end) as unknown_attempts
              from ev group by user_id
            ),
            dn as (
              select user_id, count(*) as ops,
                     sum(case when usage_accuracy = 'ACTUAL' then 0 else 1 end) as unmetered,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then input_tokens end), 0) as in_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then output_tokens end), 0) as out_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL'
                                       then coalesce(total_tokens, input_tokens + output_tokens) end), 0) as tot_tok
              from done group by user_id
            )
            insert into ai_usage_ledger (id, user_id, period_start, period_end, input_tokens, output_tokens, total_tokens,
                   completed_operations, unmetered_operations, provider_attempts, provider_cost_usd,
                   unknown_cost_attempts, created_at, updated_at)
            select gen_random_uuid(), a.user_id, :'ps'::timestamptz, :'pe'::timestamptz,
                   coalesce(d.in_tok, 0), coalesce(d.out_tok, 0), coalesce(d.tot_tok, 0),
                   coalesce(d.ops, 0), coalesce(d.unmetered, 0), a.attempts, a.cost, a.unknown_attempts, now(), now()
            from att a
            join users u on u.id = a.user_id
            left join dn d on d.user_id = a.user_id
            on conflict (user_id, period_start) do update set
                   input_tokens = excluded.input_tokens, output_tokens = excluded.output_tokens,
                   total_tokens = excluded.total_tokens, completed_operations = excluded.completed_operations,
                   unmetered_operations = excluded.unmetered_operations, provider_attempts = excluded.provider_attempts,
                   provider_cost_usd = excluded.provider_cost_usd, unknown_cost_attempts = excluded.unknown_cost_attempts,
                   updated_at = now()
            ;
            with ev as (
              select user_id, operation_id, attempt_seq, attempt_status, usage_accuracy,
                     input_tokens, output_tokens, total_tokens, cost_status, cost_usd
              from ai_usage_event
              where created_at >= :'ps'::timestamptz and created_at < :'pe'::timestamptz
                and user_id is not null and operation_id is not null
             and user_id = :'uid'::uuid 
            ),
            done as (
              select distinct on (user_id, operation_id)
                     user_id, usage_accuracy, input_tokens, output_tokens, total_tokens
              from ev where attempt_status = 'SUCCESS'
              order by user_id, operation_id, attempt_seq
            ),
            att as (
              select user_id, count(*) as attempts,
                     coalesce(sum(case when cost_status in ('PROVIDER_REPORTED','CALCULATED') then cost_usd end), 0) as cost,
                     sum(case when cost_status = 'UNKNOWN' then 1 else 0 end) as unknown_attempts
              from ev group by user_id
            ),
            dn as (
              select user_id, count(*) as ops,
                     sum(case when usage_accuracy = 'ACTUAL' then 0 else 1 end) as unmetered,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then input_tokens end), 0) as in_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then output_tokens end), 0) as out_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL'
                                       then coalesce(total_tokens, input_tokens + output_tokens) end), 0) as tot_tok
              from done group by user_id
            )
            insert into ai_usage_ledger (id, user_id, period_start, period_end, input_tokens, output_tokens, total_tokens,
                   completed_operations, unmetered_operations, provider_attempts, provider_cost_usd,
                   unknown_cost_attempts, created_at, updated_at)
            select gen_random_uuid(), a.user_id, :'ps'::timestamptz, :'pe'::timestamptz,
                   coalesce(d.in_tok, 0), coalesce(d.out_tok, 0), coalesce(d.tot_tok, 0),
                   coalesce(d.ops, 0), coalesce(d.unmetered, 0), a.attempts, a.cost, a.unknown_attempts, now(), now()
            from att a
            join users u on u.id = a.user_id
            left join dn d on d.user_id = a.user_id
            on conflict (user_id, period_start) do update set
                   input_tokens = excluded.input_tokens, output_tokens = excluded.output_tokens,
                   total_tokens = excluded.total_tokens, completed_operations = excluded.completed_operations,
                   unmetered_operations = excluded.unmetered_operations, provider_attempts = excluded.provider_attempts,
                   provider_cost_usd = excluded.provider_cost_usd, unknown_cost_attempts = excluded.unknown_cost_attempts,
                   updated_at = now()
            ;

DO $$
DECLARE l ai_usage_ledger%ROWTYPE;
BEGIN
  SELECT * INTO l FROM ai_usage_ledger WHERE user_id = '00000000-0000-0000-0000-00000000000a' AND period_start = '2026-12-01 00:00+00';
  IF l.input_tokens <> 100 OR l.output_tokens <> 50 OR l.total_tokens <> 150 THEN RAISE EXCEPTION 'user tokens wrong: % % %', l.input_tokens, l.output_tokens, l.total_tokens; END IF;
  IF l.completed_operations <> 2 OR l.unmetered_operations <> 1 THEN RAISE EXCEPTION 'operations wrong: % %', l.completed_operations, l.unmetered_operations; END IF;
  IF l.provider_attempts <> 4 THEN RAISE EXCEPTION 'attempts wrong: %', l.provider_attempts; END IF;
  IF l.provider_cost_usd <> 0.007 THEN RAISE EXCEPTION 'cost wrong (failed attempts must stay billed, unknown not zero-filled): %', l.provider_cost_usd; END IF;
  IF l.unknown_cost_attempts <> 1 THEN RAISE EXCEPTION 'unknown wrong: %', l.unknown_cost_attempts; END IF;
  IF l.period_end <> '2027-01-01 00:00+00' THEN RAISE EXCEPTION 'period_end wrong'; END IF;
END $$;

-- all users (backfill): A unchanged, B created, still one row per (user, period)
            with ev as (
              select user_id, operation_id, attempt_seq, attempt_status, usage_accuracy,
                     input_tokens, output_tokens, total_tokens, cost_status, cost_usd
              from ai_usage_event
              where created_at >= :'ps'::timestamptz and created_at < :'pe'::timestamptz
                and user_id is not null and operation_id is not null
                        ),
            done as (
              select distinct on (user_id, operation_id)
                     user_id, usage_accuracy, input_tokens, output_tokens, total_tokens
              from ev where attempt_status = 'SUCCESS'
              order by user_id, operation_id, attempt_seq
            ),
            att as (
              select user_id, count(*) as attempts,
                     coalesce(sum(case when cost_status in ('PROVIDER_REPORTED','CALCULATED') then cost_usd end), 0) as cost,
                     sum(case when cost_status = 'UNKNOWN' then 1 else 0 end) as unknown_attempts
              from ev group by user_id
            ),
            dn as (
              select user_id, count(*) as ops,
                     sum(case when usage_accuracy = 'ACTUAL' then 0 else 1 end) as unmetered,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then input_tokens end), 0) as in_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then output_tokens end), 0) as out_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL'
                                       then coalesce(total_tokens, input_tokens + output_tokens) end), 0) as tot_tok
              from done group by user_id
            )
            insert into ai_usage_ledger (id, user_id, period_start, period_end, input_tokens, output_tokens, total_tokens,
                   completed_operations, unmetered_operations, provider_attempts, provider_cost_usd,
                   unknown_cost_attempts, created_at, updated_at)
            select gen_random_uuid(), a.user_id, :'ps'::timestamptz, :'pe'::timestamptz,
                   coalesce(d.in_tok, 0), coalesce(d.out_tok, 0), coalesce(d.tot_tok, 0),
                   coalesce(d.ops, 0), coalesce(d.unmetered, 0), a.attempts, a.cost, a.unknown_attempts, now(), now()
            from att a
            join users u on u.id = a.user_id
            left join dn d on d.user_id = a.user_id
            on conflict (user_id, period_start) do update set
                   input_tokens = excluded.input_tokens, output_tokens = excluded.output_tokens,
                   total_tokens = excluded.total_tokens, completed_operations = excluded.completed_operations,
                   unmetered_operations = excluded.unmetered_operations, provider_attempts = excluded.provider_attempts,
                   provider_cost_usd = excluded.provider_cost_usd, unknown_cost_attempts = excluded.unknown_cost_attempts,
                   updated_at = now()
            ;
            with ev as (
              select user_id, operation_id, attempt_seq, attempt_status, usage_accuracy,
                     input_tokens, output_tokens, total_tokens, cost_status, cost_usd
              from ai_usage_event
              where created_at >= :'ps'::timestamptz and created_at < :'pe'::timestamptz
                and user_id is not null and operation_id is not null
                        ),
            done as (
              select distinct on (user_id, operation_id)
                     user_id, usage_accuracy, input_tokens, output_tokens, total_tokens
              from ev where attempt_status = 'SUCCESS'
              order by user_id, operation_id, attempt_seq
            ),
            att as (
              select user_id, count(*) as attempts,
                     coalesce(sum(case when cost_status in ('PROVIDER_REPORTED','CALCULATED') then cost_usd end), 0) as cost,
                     sum(case when cost_status = 'UNKNOWN' then 1 else 0 end) as unknown_attempts
              from ev group by user_id
            ),
            dn as (
              select user_id, count(*) as ops,
                     sum(case when usage_accuracy = 'ACTUAL' then 0 else 1 end) as unmetered,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then input_tokens end), 0) as in_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL' then output_tokens end), 0) as out_tok,
                     coalesce(sum(case when usage_accuracy = 'ACTUAL'
                                       then coalesce(total_tokens, input_tokens + output_tokens) end), 0) as tot_tok
              from done group by user_id
            )
            insert into ai_usage_ledger (id, user_id, period_start, period_end, input_tokens, output_tokens, total_tokens,
                   completed_operations, unmetered_operations, provider_attempts, provider_cost_usd,
                   unknown_cost_attempts, created_at, updated_at)
            select gen_random_uuid(), a.user_id, :'ps'::timestamptz, :'pe'::timestamptz,
                   coalesce(d.in_tok, 0), coalesce(d.out_tok, 0), coalesce(d.tot_tok, 0),
                   coalesce(d.ops, 0), coalesce(d.unmetered, 0), a.attempts, a.cost, a.unknown_attempts, now(), now()
            from att a
            join users u on u.id = a.user_id
            left join dn d on d.user_id = a.user_id
            on conflict (user_id, period_start) do update set
                   input_tokens = excluded.input_tokens, output_tokens = excluded.output_tokens,
                   total_tokens = excluded.total_tokens, completed_operations = excluded.completed_operations,
                   unmetered_operations = excluded.unmetered_operations, provider_attempts = excluded.provider_attempts,
                   provider_cost_usd = excluded.provider_cost_usd, unknown_cost_attempts = excluded.unknown_cost_attempts,
                   updated_at = now()
            ;
DO $$ BEGIN
  IF (SELECT count(*) FROM ai_usage_ledger) <> 2 THEN RAISE EXCEPTION 'expected exactly 2 ledger rows'; END IF;
  IF (SELECT total_tokens FROM ai_usage_ledger WHERE user_id = '00000000-0000-0000-0000-00000000000a') <> 150 THEN RAISE EXCEPTION 'A changed by refresh-all'; END IF;
  IF (SELECT completed_operations||'/'||total_tokens||'/'||provider_cost_usd FROM ai_usage_ledger WHERE user_id = '00000000-0000-0000-0000-00000000000b') <> '1/50/0.0005000000' THEN RAISE EXCEPTION 'B wrong'; END IF;
  IF (SELECT count(*) FROM ai_usage_event) <> 9 THEN RAISE EXCEPTION 'ai_usage_event was modified'; END IF;
END $$;

SELECT '3C2B CHECK PASSED' AS result;
