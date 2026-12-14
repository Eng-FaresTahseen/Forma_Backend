# AI quota settlement & reconciliation (Milestone 3C-2D)

Extends `AiQuotaReservationService` (3C-2C). Migration **017**. INTERNAL: no controller, no AI feature calls it yet (3C-2E).
The caller passes the authenticated user's id; every statement is owner-scoped (another user's id = `RESERVATION_NOT_FOUND`).

## Operations
| Operation | Use when | Result |
|---|---|---|
| `settle(user, id, SettlementRequest{operationId, in/out/total tokens, actualCostUsd, usageAccuracy, failedOperation})` | the operation finished: success, or failed with billable provider attempts | `RESERVED -> SETTLED`; `Settlement` (charged/delta/released/overage) |
| `releaseUnused(user, id)` (= `release`) | failed before any billable provider usage | `RESERVED -> RELEASED`, pending returned once |
| reaper `releaseExpired` (3C-2C, unchanged) | process died | `RESERVED -> RELEASED` when expired |

Transitions: `RESERVED -> SETTLED | RELEASED`; both final. Every transition is ONE UPDATE gated by `status='RESERVED'`.

## What settle does (one short transaction, never open during a provider call)
1. Preconditions: the user's usage events for `operationId` are stored (else `USAGE_NOT_RECORDED`); a success settlement needs a
   `SUCCESS` attempt, a failed one must have none (else `INVALID_SETTLEMENT`).
2. Gated UPDATE closes the reservation and stores the reconciliation. 0 rows -> replay (same operation = stored result,
   `replayed=true`; different operation = `SETTLEMENT_CONFLICT`; released/expired = `RESERVATION_RELEASED`).
3. Re-derives the ledger of the reservation's OWN month from `ai_usage_event` (3C-2B `refresh`, SET not ADD).
4. Subtracts the FULL reserved pending (used part is now in the settled counters, unused part is free). `CHECK pending >= 0`.
Any exception rolls all of it back. Lock order: reservation row, then ledger row.

**The ledger is not incremented by settlement.** Consumed tokens/cost come only from the stored events (3B rules), so settlement
can never double-count; `actual_*` columns are the caller's figures kept for reconciliation and are not cross-checked against
the events.

## Reconciliation
- `token_delta = charged - reserved`; `cost_delta = actual_cost - reserved_cost` (`BigDecimal`, scale 10, HALF_UP).
- Lower: released = reserved - actual. Equal: 0. **Higher**: full usage is charged through the events, `overage_tokens` /
  `overage_cost_usd` store the excess (never truncated, never negative), a WARN is logged, `findOverages(since, limit)` lists them;
  the completed operation is not rejected, and the next `reserve` is refused once `used + pending + request > limit`.
- **User tokens** (3C-2B): first `SUCCESS` attempt per operation, `ACTUAL` usage only. Retries/fallbacks never charge the user twice;
  one operation id can settle one reservation (`UNIQUE(user_id, operation_id)` -> `DUPLICATE_OPERATION`).
- **Failed operation with billable attempts** (`failedOperation=true`, outcome `FAILED_BILLABLE`): user tokens charged = 0 (no
  successful user-visible output; policy of 3C-2B), but every attempt's cost stays in `provider_cost_usd` (counts against the cost
  allowance). Provider tokens unknown stay NULL.
- **Unknown/estimated**: tokens not `ACTUAL` -> `charged/token_delta` NULL (unknown, not 0); no cost -> `cost_status=UNKNOWN`,
  `actual_cost_usd`/`cost_delta` NULL. The ledger counts them as `unmetered_operations` / `unknown_cost_attempts` (floor).

## Unresolved limitations
1. Unknown usage/cost: the whole reservation is released (a closed reservation cannot keep pending forever), so the user
   allowance is a floor for those operations. They are flagged (`usage_accuracy`/`cost_status` UNKNOWN, WARN log).
2. An operation id with no stored events cannot be settled; the pipeline must store attempts first (3B recorder never throws, so a
   lost event write means release, not settle).
3. A reservation expired but not yet reaped can still be settled (the usage is real); once reaped it cannot.
4. Month attribution is per attempt (3C-2B limitation 4): an operation straddling midnight of the 1st may charge two ledgers while
   only the reservation's month gets its pending returned.
5. Mock tests only; PostgreSQL behaviour is unverified (see checklist).
