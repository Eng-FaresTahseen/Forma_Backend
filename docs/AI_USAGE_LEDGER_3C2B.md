# Monthly AI usage ledger (Milestone 3C-2B)

Table `ai_usage_ledger` (migration `015_ai_usage_ledger.sql`, entity `AiUsageLedger`, repository
`AiUsageLedgerRepository`, service `AiUsageLedgerService`, periods `AiUsageLedgerPeriods`). One row per user per month,
unique on `(user_id, period_start)`. **Derived from `ai_usage_event` (3B); no second tracking system.** Nothing enforces,
reserves or hooks into AI calls yet, there is no controller, and no ledger is refreshed automatically.

## Two accounting dimensions
| Dimension | Columns | Source rule |
|---|---|---|
| **User consumption** | `input_tokens`, `output_tokens`, `total_tokens`, `completed_operations`, `unmetered_operations` | Per `operation_id`, the **first** attempt with `attempt_status='SUCCESS'`. Tokens only when `usage_accuracy='ACTUAL'`; a completed operation with estimated/unreported usage adds 0 tokens and is counted in `unmetered_operations`. Fallbacks/retries inside one operation are never added. |
| **Provider cost** | `provider_attempts`, `provider_cost_usd`, `unknown_cost_attempts` | **Every** attempt, including failed billable ones. Cost = `cost_usd` of `PROVIDER_REPORTED`/`CALCULATED` attempts. `UNKNOWN` attempts are counted, never zero-filled, so `provider_cost_usd` is a **floor**, not an exact total. |

Excluded: events without `user_id` (system) and without `operation_id` (pre-3B-1 legacy rows).

## Period
`[period_start, period_end)`: local midnight on the 1st to local midnight on the 1st of the next month, in
`coach.quota-timezone` (env `COACH_QUOTA_TIMEZONE`, default UTC; invalid -> UTC). Stored as `timestamptz`, so old rows keep
their exact boundaries. **Do not change the zone while ledgers exist**: new rows would use different boundaries and overlap old ones.
An attempt belongs to the month of its own `created_at`.

## Writing and reading
- `getOrCreate*`: `INSERT ... ON CONFLICT DO NOTHING` then select: concurrent callers cannot create duplicates.
- `refresh(user, period)` / `refreshAllUsers(month)`: one SQL statement aggregates in the database and upserts with
  **SET** (not add), so it is idempotent. Use `refreshAllUsers` as the backfill for any month (`ai_usage_event` is never modified).
- `findCurrent` / `findForMonth`: read-only. Historical rows are kept; nothing is reset.
- Callers must pass the authenticated user's id from server-side security context. There is no public API (3C-2E).

## Limitations (exact)
1. **No user-request id.** `operation_id` is one id per `AiRouter.generate` call. A structured-plan **repair** call and a
   `COACH_SUMMARY` call have their own `operation_id`, so one user-visible request can count as several completed operations
   (their tokens do count: they are real resources consumed for that user). Fixing this needs a request/correlation id on
   `ai_usage_event` written by the conversation service; not invented here.
2. Legacy rows (no `operation_id`/`usage_accuracy`) are excluded, so months before 3B-1 are incomplete. Effective start =
   the first month containing events with an `operation_id`; earlier months are not guessed.
3. The ledger is **not live**: it is as fresh as its last `refresh`. 3C-2C must refresh (or add increments) before reading.
4. Month attribution is per attempt; an operation straddling midnight on the 1st can split across two months.
5. A ledger whose events later disappear is not zeroed by refresh (refresh only writes users that still have events).
6. `provider_cost_usd` is not compared with `plan_ai_entitlement.monthly_cost_budget_usd` anywhere yet.
