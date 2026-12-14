# Local verification checklist - 3C-2B (also repeats the open 3C-2A items)

Local throw-away database only; never Supabase/production. **Nothing below was run by Claude** (no Maven, JDK or PostgreSQL in the sandbox).

1. `mvn -q test`: new `service/AiUsageLedgerTest` (periods, zones, boundaries, service orchestration, mocks only) and
   3C-2A `PlanEntitlementTest`. Confirm the new JPA entities (`AiUsageLedger`, `PlanAiEntitlement`) start with Hibernate validation.
2. `createdb forma_3c2b && psql -v ON_ERROR_STOP=1 forma_3c2b -f db/verification/3c2b_ledger_check.sql`; last line must be
   `3C2B CHECK PASSED`. Covers: unique (user, period), duplicate insert, idempotent refresh (twice), refresh-all (twice), retry/fallback
   charged once, failed attempts still billed, unknown cost not zero-filled, legacy/system/boundary rows excluded, `ai_usage_event` untouched.
3. Not covered by the script: true parallel sessions (see `3b3_spend_race_session.sql` for the pattern); run two `psql` sessions
   each executing the `insert ... on conflict do nothing` for the same user/period and confirm one row.
4. Dry run on a restored copy of real data: apply 014 and 015, then `refreshAllUsers` for the last month from a scratch caller
   and compare `sum(total_tokens)` with a manual `ai_usage_event` query (SUCCESS attempts, ACTUAL accuracy).
5. Start the app: Spring must construct `AiUsageLedgerService` (two constructors; the public one is `@Autowired`).
