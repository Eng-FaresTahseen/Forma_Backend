# Local verification checklist - 3B-3

Run only against a local throw-away database; never Supabase/production, never live providers.

1. `mvn -q test` (user must run; NOT run by Claude).  Expected new tests: `SpendGuardTest` 28, `AiRouterSpendTest` 8, `AiSpendAdminServiceTest` 4, `AdminSpendAccessTest` 3, `SpendDenialQuotaTest` 1.
2. Throw-away local PostgreSQL only: follow `db/verification/README_3B3.md` (statement check and 40-way race).
3. Start the app without ceilings: log shows the ENFORCE warning; paid coach calls answer 503; an OpenRouter-free-only chain still answers.
4. Set ceilings, call the coach: `GET /api/admin/ai-spend/overview` as ADMIN shows `reservedUsd` back at 0 and `settledUsd` > 0; as a normal user the same URL answers 403.
5. Set `AI_BUDGET_DAILY_USD=0.0001`: second request answers 503, user `remaining` is unchanged (refunded).
