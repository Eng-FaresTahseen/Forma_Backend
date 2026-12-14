# Local verification checklist - 3C-1

Local throw-away database only; never Supabase/production.

1. `mvn -q test` (**NOT run by Claude**: Maven Central was unreachable in the build sandbox). New/changed tests: new `service/PlanCatalogueTest` (12), `SubscriptionServiceTest.legacyPremiumRowIsTreatedAsProAndManualExtendKeepsExpiryAndAudit` (1); updated expectations in `SubscriptionServiceTest`, `RedemptionCodeServiceTest`, `FoodAnalysisServiceTest`, `CoachPlansTest`, `AdminAnalyticsServiceTest`.
2. SQL migration check (this one **was** run by Claude on a throw-away PostgreSQL 16.15):
   `createdb forma_3c1 && psql -v ON_ERROR_STOP=1 forma_3c1 -f db/verification/3c1_premium_to_pro_check.sql` from the repo root; last output line must be `3C1 CHECK PASSED`.
3. Dry run on a copy of real data: restore a snapshot into a local DB, run `psql -f db/migrations/013_plan_catalogue_and_pro_rename.sql` and compare before/after:
   `SELECT subscription_plan, count(*), count(subscription_expires_at) FROM users GROUP BY 1;` (PREMIUM rows become PRO with the same counts; no PREMIUM left).
4. Start the app against the migrated copy: `SELECT * FROM plan_catalogue ORDER BY display_order;` shows FREE/PRO/MAX; MAX `active=false`.
5. Start the app against a DB where 013 has NOT run (ddl-auto only): the seeder creates the three rows; existing PREMIUM users still get Pro limits (`GET /api/coach/usage` -> `"plan":"PRO"`).
6. As an existing Pro user: `GET /api/coach/usage` -> `plan PRO`, same daily limit and expiry behaviour; as ADMIN without a plan: `GET /api/admin/me` -> `role ADMIN`, `plan FREE`.
7. As ADMIN: activate/extend/deactivate a user (`PUT /api/admin/users/{id}/subscription`), approve a request, redeem a code: each writes an audit row with `PRO`; the old audit rows are listed with `PRO` and unchanged in the table.
8. `GET /api/admin/analytics/ai?plan=premium` and `?plan=PRO` return the same totals (both spellings); `?plan=MAX` answers 400.
9. Confirm `.env` files in use still start with the old `*_PREMIUM_*` names, then switch to `*_PRO_*`.
