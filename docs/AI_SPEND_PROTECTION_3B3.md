# Shared provider and platform spend protection (3B-3)

Forma's provider keys are shared by every user. Per-user quotas cannot stop many users draining one Groq/OpenRouter/Gemini account, so a durable budget guard sits in front of **every paid provider attempt**. USD, provider inference only (the 3B-2 cost model; no fees, taxes, FX, hosting).

## 1. Before you deploy (important)
With the defaults (`AI_BUDGET_MODE=ENFORCE`) **paid attempts are denied until both overall ceilings are set**. Set at least:

    AI_BUDGET_DAILY_USD=5
    AI_BUDGET_MONTHLY_USD=100

Zero-priced routes (explicit $0 price, e.g. the OpenRouter `:free` model) keep working without ceilings. Groq models currently have **no verified price** (3B-2), so by default they are denied as `UNKNOWN_PRICE`. Either add a verified price version to `ai_model_price`, or choose an explicit conservative reserve: `AI_BUDGET_UNKNOWN_PRICE_POLICY=RESERVE_FLAT` and `AI_BUDGET_UNKNOWN_PRICE_RESERVE_USD=0.005` (each unknown-price attempt then reserves, and is settled at, that amount).

## 2. Configuration (all outside source code)
| Env | Default | Meaning |
|---|---|---|
| `AI_BUDGET_MODE` | `ENFORCE` | `ENFORCE` = overall ceilings required. `DEV_UNLIMITED` = missing ceilings mean no limit (still tracked, loud startup warning). A typo means ENFORCE. |
| `AI_BUDGET_DAILY_USD`, `AI_BUDGET_MONTHLY_USD` | unset | Overall Forma ceilings. |
| `AI_BUDGET_{GROQ,OPENROUTER,GEMINI}_{DAILY,MONTHLY}_USD` | unset | Optional per-provider ceilings. A provider without its own ceiling is bounded only by the overall one. |
| `AI_BUDGET_WARN_PERCENTS` | `70,85,95` | Warning thresholds (1-99). Hard stop is always 100%. |
| `AI_BUDGET_TIMEZONE` | `UTC` | Time zone of the windows. |
| `AI_BUDGET_UNKNOWN_PRICE_POLICY` / `_RESERVE_USD` | `FAIL_CLOSED` / unset | See section 1. A flat reserve of 0 is rejected (never "unknown = free"). |
| `AI_BUDGET_CHARS_PER_TOKEN`, `_IMAGE_TOKENS`, `_MESSAGE_TOKENS` | `2.0`, `2000`, `16` | Conservative input-token estimate. |
| `AI_BUDGET_RESERVATION_TTL_SECONDS` | `120` | Raised automatically to `ai.total-budget-seconds + ai.attempt-timeout-seconds + 15`. |
| `AI_BUDGET_EXPIRED_NO_EVENT` | `ASSUME_SPENT` | Expired reservation with no usage event: assume the maximum was spent, or `RELEASE`. |
| `AI_BUDGET_FREE_PLAN_MAX_ATTEMPT_USD` | `0.05` | FREE plan never runs an attempt whose maximum exposure is above this. |
| `AI_BUDGET_FREE_PAID_FALLBACK_AFTER_THROTTLE` | `false` | Default: once a route was rate limited in this request, FREE traffic is not moved to a paid model. |

An unparsable or negative ceiling counts as **0** (blocks), never unlimited.

**Windows:** a window is the LOCAL calendar date (budget time zone) of its first day: DAILY from local midnight, MONTHLY from local midnight on the 1st. A reservation settles in the window it was made in, even across midnight.

## 3. Lifecycle
1. **admit** (before every provider call, each fallback and each transient retry separately): max exposure = `ceil(chars/charsPerToken) + images + messages` input tokens x highest input/cached/vision rate + `maxOutputTokens` x output rate, from the 3B-2 price version in force.
   - explicit zero price -> no reservation (provider rate limits still apply);
   - no price -> denied (`UNKNOWN_PRICE`) unless an explicit flat reserve is configured;
   - ENFORCE without overall ceilings -> denied (`NOT_CONFIGURED`); ledger unreachable -> denied (`STORE_UNAVAILABLE`);
   - one short REQUIRES_NEW transaction reserves against provider-daily, provider-monthly, overall-daily, overall-monthly (all or nothing) and commits **before** the provider call.
2. **settle** (after the attempt, never throws): provider-reported cost > calculated cost; unused reservation released; actual above reserved = **overrun** (recorded, counted as spent); failed attempt with usage keeps its billable cost; failed attempt without usage (`NO_USAGE`) releases everything; cost `UNKNOWN` settles at the reserved maximum and is flagged.
3. **recovery**: a reservation still open after its expiry is closed from the stored usage event (known cost -> that cost; `NO_USAGE` -> release; unknown/no event -> assume maximum spent, or release by config). Runs opportunistically (at most every 30 s per instance) and is safe on every instance at once.
4. A zero-priced route that reports a non-zero billed cost is recorded as unreserved spend (overrun), once per attempt.

Router: a denied candidate is skipped without a provider call and without using a candidate slot; if all remaining candidates were denied the call fails with `AiUnavailableException.BUDGET_EXHAUSTED` (callers answer 503 and refund the user quota like any failure; no spend detail reaches users). A 429 with `Retry-After` hard-rests that model (never called before the provider's time, capped at 15 min); 429 is never retried inside the same request.

## 4. Admin API (ADMIN only, `/api/admin/**`; read-only)
- `GET /api/admin/ai-spend/overview` current daily/monthly: ceiling, reserved, settled, committed, remaining, percent, state (`OK|WARNING|HARD_STOP|NO_CEILING|UNCONFIGURED|UNLIMITED`), overrun, unknownCostCount, deniedCount, firstHardStopAt; per provider and `ALL`; open reservation count.
- `GET /api/admin/ai-spend/periods?page&size&scope&periodType` window history (page 0-based, size 1-100).
- `GET /api/admin/ai-spend/reservations?page&size&kind=ALL|OPEN|UNKNOWN_COST|OVERRUN`.
Errors follow the existing shape (400 bad paging/filter, 401 anonymous, 403 non-admin). No user ids, prompts or provider bodies.

## 5. Logs
`WARN` once per threshold crossing (the database tells exactly one caller about each crossing), `ERROR` once at hard stop, `WARN` per overrun / unknown-cost settlement; repeated denials of the same kind are logged at most once per 10 minutes per instance. No metrics registry exists in the project, so there are no metrics beyond the admin counters.

## 6. Migration
`db/migrations/012_ai_spend_protection.sql` (Hibernate `ddl-auto=update` creates the same tables from `AiSpendPeriod` / `AiSpendReservation`). Next free number: 013.

## 7. Local verification checklist
1. `mvn -q test` (user must run; NOT run by Claude).  Expected new tests: `SpendGuardTest` 28, `AiRouterSpendTest` 8, `AiSpendAdminServiceTest` 4, `AdminSpendAccessTest` 3, `SpendDenialQuotaTest` 1.
2. Throw-away local PostgreSQL only: follow `db/verification/README_3B3.md` (statement check and 40-way race).
3. Start the app without ceilings: log shows the ENFORCE warning; paid coach calls answer 503; an OpenRouter-free-only chain still answers.
4. Set ceilings, call the coach: `GET /api/admin/ai-spend/overview` as ADMIN shows `reservedUsd` back at 0 and `settledUsd` > 0; as a normal user the same URL answers 403.
5. Set `AI_BUDGET_DAILY_USD=0.0001`: second request answers 503, user `remaining` is unchanged (refunded).
