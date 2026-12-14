# Monthly AI quota reservation (Milestone 3C-2C)

Foundation only. **Nothing in the AI request pipeline calls it yet**, there is no controller, no settlement (added in 3C-2D, see `AI_QUOTA_SETTLEMENT_3C2D.md`) and no
limits are changed. Path: `user -> effective plan -> entitlement (3C-2A) -> ledger (3C-2B) -> reservation`.

## Data model (migration `016_ai_quota_reservation.sql`)
- `ai_usage_ledger.pending_tokens bigint NOT NULL DEFAULT 0`, `pending_cost_usd numeric(20,10) NOT NULL DEFAULT 0`,
  `CHECK (both >= 0)`. Settled usage stays in the 3C-2B columns; reserved-not-settled amounts live **only** in `pending_*`.
- `ai_quota_reservation`: `id`, `user_id`, `ledger_id` (fixes user **and** month: ledger is unique per user+period), `feature`,
  `reserved_tokens` (> 0), `reserved_cost_usd` (> 0, `BigDecimal`), `status` (`RESERVED|RELEASED|SETTLED`), `idempotency_key`
  (nullable, `UNIQUE (user_id, idempotency_key)`), `created_at`, `expires_at`, `closed_at` (release/settlement time).
  CHECK: `RESERVED` iff `closed_at IS NULL`. Partial index on open reservations by expiry (reaper).
- `SETTLED` exists in the schema/enum for 3C-2D; nothing sets it here.

## Reserve (`AiQuotaReservationService.reserve`)
Caller passes the authenticated user id (from the security context), feature, max tokens, max USD, optional key. Then:
1. user -> `getEffectivePlan()` (expired PRO = FREE; a stored MAX = FREE, MAX is never granted) -> `PlanEntitlementService.findEffective`
   (no entitlement = refused, so an inactive MAX can never reserve);
2. feature -> access level (`COACH_CHAT`/`COACH_SUMMARY` coach, `COACH_WORKOUT_PLAN`, `COACH_NUTRITION_PLAN`,
   `FOOD_IMAGE_ANALYSIS`); unknown feature or `DISABLED` = refused. `LIMITED` still reserves (its feature quota is enforced elsewhere);
3. get/create the month's ledger; insert the reservation; recompute settled usage from `ai_usage_event` (`refresh`);
4. **one atomic conditional UPDATE** adds pending only if
   `total_tokens + pending_tokens + req <= monthlyTotalTokens` **and** `provider_cost_usd + pending_cost_usd + req <= monthlyCostBudgetUsd`.
   0 rows = refused (`TOKENS_EXHAUSTED` / `COST_EXHAUSTED`) and the exception rolls the reservation insert back.

Tokens and cost are checked and stored separately. Optional input/output sub-allowances are **not** enforced here (reservation
carries one token figure). `provider_cost_usd` is the 3C-2B floor: unknown-cost attempts are not in it (`unknown_cost_attempts`).

## Cost policy
The caller supplies conservative maximums (using the 3B-2 price data / `SpendEstimator`; not recomputed here). Cost `null` =
unknown: the configured `ai.quota.fallback-reserve-usd` is used, and **when empty (default) the request is rejected**
(`COST_UNKNOWN`). Zero/negative amounts are rejected; USD is rounded **up** to 10 decimals.

## Concurrency
PostgreSQL only; no Java lock. One short transaction, committed **before** any provider call. The UPDATE's row lock serialises a
user's concurrent reservations (re-checks the committed row), across instances. Lock order is always reservation row -> ledger row
(one ledger row per user+month), so there is no lock cycle; the reaper takes one reservation per transaction.
Idempotency: a duplicate `(user, key)` blocks on the unique index until the first transaction ends, then returns the original
(`replayed=true`, **no second pending charge**); same key with different feature/amounts = `IDEMPOTENCY_CONFLICT`.
A replayed reservation may already be `RELEASED` (e.g. expired): callers must check `status == RESERVED` before using it.

## Release / lookup / expiry
- `release(userId, id)`: status-gated `UPDATE ... WHERE id AND user_id AND status='RESERVED'`; only the call that changes the row
  gives pending back, so repeats are no-ops (`RELEASED`, `ALREADY_RELEASED`, `SETTLED`, `NOT_FOUND`; another user's id = `NOT_FOUND`).
  The CHECK makes an over-release fail loudly rather than go negative.
- `find(userId, id)`: owner-scoped, internal.
- Expiry: `AiQuotaReservationReaper` (existing `@Scheduled` support, `ai.quota.reaper-interval-ms` 60 s, batch 50) calls
  `releaseExpired` per reservation (`... AND status='RESERVED' AND expires_at <= now`), exactly once even with several instances.
  `reapOnce(now)` is the explicit operation. TTL default 300 s (`ai.quota.reservation-ttl-seconds`, min 30) must exceed the longest AI call.
  If the app is down, expired reservations keep capacity blocked until it restarts (conservative). Expiry is **not** applied lazily inside `reserve`.

## Limitations
- Not wired into any AI feature; settlement exists since 3C-2D (`AI_QUOTA_SETTLEMENT_3C2D.md`); the pipeline (3C-2E) must settle or release on every path.
- Between provider completion and settlement the usage may be counted both as settled (after a ledger refresh) and pending
  (conservative, short).
- A reservation that outlives its TTL while a slow call is still running will be released by the reaper (capacity freed early);
  keep the TTL above the router budget.
- Config values (`ai.quota.*`) are starting values, not verified platform limits.
