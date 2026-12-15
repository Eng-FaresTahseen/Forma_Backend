# AI plans, entitlements and configuration (FREE / PRO / MAX)

Status: AI backend ready for Flutter integration. Migration 021 is the last change of this milestone.

## 1. Plans

| | FREE | PRO | MAX (internal) |
|---|---|---|---|
| Catalogue | active, public | active, public, purchasable | **active, hidden, NOT purchasable**, price 0.00 |
| Monthly tokens (`plan_ai_entitlement`) | 60,000 | 400,000 | **1,200,000** |
| Monthly spend allowance (USD) | 0.02 | 0.35 | **1.05** |
| Coach / workout plan / nutrition plan | ENABLED | ENABLED | ENABLED |
| Food image analysis | DISABLED | LIMITED | **ENABLED** |
| Coach messages per day | 10 | 100 | **300** |
| History turns per request | 6 | 12 | **20** |
| Max output tokens per request | 800 | 1500 | **3000** |
| Food images per day | 0 | 5 | **15** |
| Models / routes | free chain | PRO chain | **PRO chain unless `AI_ROUTE_MAX_*` set** |
| Queue head start | none | PRO value | same as PRO |

### MAX assumptions (PROVISIONAL, not verified against provider prices or real usage)
* Monthly tokens and spend are **3x PRO** with the same implied cost per token, so MAX cannot outspend its own token allowance more than PRO can. Daily messages 3x, history turns about 1.7x, output tokens 2x, images 3x.
* ENABLED never means unlimited: the monthly allowances and the daily limits still apply, and spend protection still applies on top.
* "Per-request limits" are the existing per-plan knobs (max output tokens, history turns), which also size the quota reservation. No new column or quota system was added.
* MAX uses the PRO models/providers unless `AI_ROUTE_MAX_TEXT` / `AI_ROUTE_MAX_VISION` are set, so enabling MAX introduces no unconfigured provider.
* All values are configurable: initial allowance seed `PLANS_SEED_AI_MAX_*` (insert-if-missing; afterwards the DB row is the source of truth and is edited through the existing admin entitlement API), limits `COACH_MAX_*`, `COACH_IMAGE_MAX_DAILY`.
* A startup warning is logged if MAX is configured no better than PRO.

### How MAX is wired (no MAX checks scattered around)
* `UserPlan` gained `MAX` and `isPaid()`. Code asks `isPaid()` (queue priority, paid routing, free-plan spend policy) or looks the plan up by code (`PlanCodes`, `CoachPlans.forPlan`, `ImageQuotaService`, `RoutingTable`).
* Quota reservation/settlement are unchanged: they resolve `user.getEffectivePlan().name()` to a `plan_ai_entitlement` row, so MAX uses its own row. Settlement is plan-agnostic.
* The lifecycle service accepts any **paid tier**. A plan that is not purchasable (MAX) can only be granted with source `ADMIN`; requests, redemption codes and payments are refused (400). A redemption/approval for PRO on an active MAX user returns **409** (no silent tier change or extension).
* **Expiry**: an expired MAX counts as FREE immediately (`User.getEffectivePlan`) and the existing sweep closes the term, clears the plan and writes an `EXPIRED` audit row with previous plan `MAX`.
* ADMIN role never implies a plan. Nothing assigns MAX automatically.
* Admin user list: plan filter now accepts `MAX`; filter `PRO` matches PRO only. Dashboard "active paid" counts include MAX.

### Migration 021 (`db/migrations/021_max_plan_ai_entitlement.sql`)
Idempotent, one transaction, no deletes. Activates MAX only if it is still in its reserved state (inactive, unpriced); keeps it hidden and not purchasable; sets price 0.00 (a term needs a price snapshot; nobody is charged); inserts the MAX entitlement if missing; aborts if MAX would be public/purchasable. Run it **before or with** deploying this code (the seeders would create the same rows on startup anyway, but they do not update an existing inactive MAX row, so the migration is required).

## 2. Granting MAX to one test account (existing API, audited)

Requires an ADMIN JWT. Target: the user's UUID (`userId`).

```
POST /api/admin/users/{userId}/subscription/activate-term
Authorization: Bearer <admin JWT>
Content-Type: application/json

{ "planCode": "MAX", "billingInterval": "MONTHLY", "note": "Internal AI testing" }
```
(`billingInterval`: `MONTHLY` or `ANNUAL`. Response: term view with `plan: "MAX"`, period end, and the user brief with `plan: "MAX"`, `subscriptionState: "ACTIVE"`.)

Procedure
1. Apply migration 021 to the database.
2. Deploy this build. Check the startup log has no migration/seeding errors.
3. Log in as admin and find the account's id: `GET /api/admin/users?q=<email or name>` (the id is in the result; `GET /api/admin/users/{userId}` shows one user).
4. Send the request above.
5. Verify: the response has `plan: "MAX"` and `subscriptionState: "ACTIVE"`; `GET /api/admin/subscriptions/users/{userId}/audit` lists an `ACTIVATE` row (previous FREE, new MAX, your admin id). The test account sees MAX from `GET /api/subscription` and its limits from `GET /api/subscription/entitlements`.
6. Other operations on the same account, all through the lifecycle service and audited: `POST /api/admin/users/{userId}/subscription/change-plan` (body like activate-term, switches PRO<->MAX), `PUT /api/admin/users/{userId}/subscription` with `{"action":"EXTEND","durationDays":30}` or `{"action":"DEACTIVATE"}` (back to FREE). Note: the legacy `PUT ... {"action":"ACTIVATE"}` still grants PRO only; use `activate-term` for MAX. Never edit `users.subscription_plan` by hand.

Notes: a granted term runs one month (or year); when it ends the account returns to FREE by itself. If the test account is an ADMIN account it can be granted MAX like any other user (explicit grant only).

## 3. AI configuration audit

### Required environment variables (names only; never commit values)
Core: `DATABASE_URL`, `JWT_SECRET`.
Providers (at least one with its model(s) reachable by the routes):
* `GEMINI_API` (comma-separated keys allowed; older `GEMINI_API_KEYS` / `GEMINI_API_KEY` still work). Default model `COACH_MODEL=gemini-3.5-flash-lite`.
* `GROQ_API` (Groq models `AI_GROQ_FREE_MODEL`, `AI_GROQ_PRO_MODEL`).
* `OPENROUTER_API` (model `AI_OPENROUTER_MODEL`, default is a `:free` model).
Routes are optional (`AI_ROUTE_FREE_TEXT`, `AI_ROUTE_PRO_TEXT`, vision variants, new `AI_ROUTE_MAX_TEXT/VISION`); blank = built-in defaults.

### Required to make PAID provider attempts work (the blocker)
`AI_BUDGET_MODE` defaults to `ENFORCE` (a typo also means ENFORCE). In ENFORCE both overall ceilings are mandatory:
* `AI_BUDGET_DAILY_USD`  (currently unset = null)
* `AI_BUDGET_MONTHLY_USD` (currently unset = null)

Without them every paid-provider attempt is denied (fail closed). Per-provider ceilings (`AI_BUDGET_GEMINI_*`, `AI_BUDGET_GROQ_*`, `AI_BUDGET_OPENROUTER_*`, daily/monthly) are optional.

**Recommended initial values (RECOMMENDATION ONLY, set your own after checking your provider billing):** a small testing envelope, for example `AI_BUDGET_DAILY_USD=1.00` and `AI_BUDGET_MONTHLY_USD=10.00`, with `AI_BUDGET_MODE=ENFORCE` kept. Keep the daily ceiling at or below the monthly ceiling divided by ~10 so one bad day cannot consume the month. Optionally cap Gemini separately (`AI_BUDGET_GEMINI_DAILY_USD=1.00`, `AI_BUDGET_GEMINI_MONTHLY_USD=10.00`). Do not use `DEV_UNLIMITED` outside local development.

### Model and pricing configuration
Seeded price versions (`AiPriceSeeder`, only verified prices): `GEMINI gemini-3.5-flash-lite` (USD 0.30 in / 2.50 out per 1M tokens) and the `:free` OpenRouter Llama model (0/0). **Not priced**: Groq `llama-3.1-8b-instant`, Groq `llama-3.3-70b-versatile` (no public price) and any other Gemini model (e.g. a different `COACH_PRO_MODEL` / `COACH_MAX_MODEL`). With the default `AI_BUDGET_UNKNOWN_PRICE_POLICY=FAIL_CLOSED`, unpriced paid models are denied. Options, choose one:
1. Route paid plans only to priced models (Gemini flash-lite, OpenRouter free), or
2. insert a verified price version for the model you use into `ai_model_price`, or
3. `AI_BUDGET_UNKNOWN_PRICE_POLICY=RESERVE_FLAT` plus `AI_BUDGET_UNKNOWN_PRICE_RESERVE_USD=<explicit value > 0>` (your decision; none is invented here).

If `COACH_PRO_MODEL` / `COACH_MAX_MODEL` are set to a model other than the seeded one, it needs a price version too.

### Optional with safe defaults
`AI_BUDGET_TIMEZONE`, `AI_BUDGET_WARN_PERCENTS`, `AI_QUOTA_*`, `AI_SCHEDULER_*`, `COACH_*` limits, `COACH_IMAGE_*`, `PLANS_SEED_*`.

### Checklist for a working paid request on Vercel
`DATABASE_URL`, `JWT_SECRET`, a provider key (`GEMINI_API` is the minimum for the default routes), `AI_BUDGET_DAILY_USD`, `AI_BUDGET_MONTHLY_USD`, migration 021 applied, MAX granted to the test account, and the model used has a price version (default Gemini flash-lite does).

## 4. Verification status
See the delivery notes: tests were written (`MaxPlanTest` plus updated assertions in existing tests) but the Maven suite could not be run in the build sandbox. PostgreSQL concurrency, the real SQL of the ledger update and the migration were not exercised.
