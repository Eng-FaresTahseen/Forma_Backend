# Local verification checklist, 3C-2D (local throw-away PostgreSQL only; never Supabase/production)
1. `mvn -q test -Dtest=AiQuotaSettlementTest,AiQuotaReservationTest` (needs Maven Central or an offline cache; NOT run by Claude).
2. `createdb forma_3c2d && psql -v ON_ERROR_STOP=1 forma_3c2d -f db/verification/3c2d_settlement_check.sql` -> last line `3C2D CHECK PASSED`.
3. Apply 014-017 to a local DB and start the app with `spring.jpa.hibernate.ddl-auto=update`: confirm no schema diff for
   `ai_quota_reservation` (new columns, `uk_ai_quota_res_user_operation`) and that `AiQuotaReservationService` wires (new `AiUsageEventRepository` argument).
4. Two psql sessions: reserve R (pending P). Session A `BEGIN; <SETTLE_SQL for R>;` (do not commit). Session B runs the same
   SETTLE_SQL: it must block, then return 0 rows after A commits. Repeat with B running the RELEASE_SQL: 0 rows. Pending must have
   been subtracted exactly once (A's transaction: refresh + `subtractPending`).
5. Insert two `ai_usage_event` attempts for one operation (one FAILED, one SUCCESS, same `operation_id`), settle, and check the
   ledger: tokens counted once, `provider_cost_usd` = both attempts, `pending_*` back to its previous value.
6. Settle with a failing step (e.g. rename the ledger table inside a transaction): reservation must stay `RESERVED`.
