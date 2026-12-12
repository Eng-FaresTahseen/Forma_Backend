# Shared AI scheduler (Milestone 2C-1)

Status: **implemented, statically reviewed only. Not compiled, not run, never tested against PostgreSQL or a provider.**

## What it does
Every AI operation takes a turn in one PostgreSQL-coordinated queue before it reaches `AiRouter`:

| Operation | Feature name | Call site (all use `AiGateway`) |
|---|---|---|
| Legacy chat | `COACH_CHAT` | `CoachService.ask` |
| Conversation chat, WORKOUT_PLAN, NUTRITION_PLAN (+ repair calls) | `COACH_CHAT`, `COACH_WORKOUT_PLAN`, `COACH_NUTRITION_PLAN` | `CoachConversationService.callRouter` |
| Conversation summary | `COACH_SUMMARY` | `CoachConversationService.maybeSummarize` |
| Food photo analysis (+ text repair call) | `FOOD_IMAGE_ANALYSIS` | `FoodAnalysisService.callRouter` |

`AiGateway` (new interface) is what these services inject. `AiRouter` implements it unchanged (provider choice, fallback,
cooldowns, usage rows). The `@Primary` bean `ScheduledAiGateway` wraps the router. **A new AI feature must inject `AiGateway`,
never `AiRouter`**, or it bypasses the queue. Provider order/fallback semantics are untouched.

## Design: tickets, not a work queue
The prompt lives only in the memory of the instance serving the HTTP request, so the database never holds work, only a
**ticket** (`ai_job`, no prompt/image/answer columns):

1. `enqueue` (one short transaction, under a PostgreSQL transaction-level advisory lock): reap expired rows, check per-user limit,
   queue depth and the FREE share, insert a `QUEUED` ticket, try to dispatch at once.
2. **Dispatch** (same lock): count slots held (`GRANTED`+`RUNNING`), read the `QUEUED` tickets (`FOR UPDATE SKIP LOCKED`), rank
   with `AiJobQueuePolicy`, mark the best N `GRANTED` (N = `max-concurrent` - held). Any instance may grant any ticket: a grant is only a
   state change.
3. The **owning instance** polls its ticket (short transaction, every `poll-interval-millis` + jitter, only while `QUEUED`).
   On `GRANTED` it does `start` (`GRANTED`->`RUNNING`, lease extended), calls the router **with no DB connection held**, then
   `finish` (`COMPLETED`/`FAILED`) in another short transaction.
4. Only the owner ever executes a ticket. A ticket whose owner crashed is **never re-queued or run by someone else**: its
   grant lease (default 10 s) or execution lease (default 75 s) expires and the slot is reclaimed (`EXPIRED`).

Why advisory lock + counts and not only SKIP LOCKED: the global concurrency limit is a *count*, and SKIP LOCKED does not make a
count race-free. The advisory lock (`pg_advisory_xact_lock`) serialises admission/dispatch; it is released at commit, so it works
through transaction poolers (PgBouncer/Supabase pooler) and never spans an AI call. SKIP LOCKED still keeps dispatch from
blocking on a row an owner is cancelling.

All times (`enqueued_at`, deadlines, leases) come from the database clock `now()`, so instance clock skew cannot reorder the queue.

## Priority and fairness
`score = secondsWaited + boost`; PREMIUM boost = `premium-head-start-seconds` (15), FREE = 0; highest score is granted first.
Everybody ages equally, so a FREE request that has waited longer than the head start outranks every PREMIUM request that
arrives later: continuous Premium load delays Free by at most about the head start plus the work already ahead of it, never forever.
The boost is stored on the ticket, so changing configuration does not reorder tickets already waiting.
Same policy for chat, plans, summaries and vision. The only product rule: summaries wait at most `summary-max-wait-seconds`
(5 s) because they run after the answer is saved and are retried on the next message.

## Bounds (all configurable; starting values, NOT verified platform limits)
| Property (env) | Default | Meaning |
|---|---|---|
| `ai.scheduler.enabled` (`AI_SCHEDULER_ENABLED`) | true | false = bypass entirely (emergency) |
| `max-concurrent` (`AI_SCHEDULER_MAX_CONCURRENT`) | 4 | provider operations at once across ALL instances |
| `max-queue-depth` | 40 | waiting tickets in total; beyond it 503 |
| `max-free-queue-depth` | 30 | waiting tickets FREE may hold (room is kept for PREMIUM) |
| `max-active-per-user` | 3 | queued+running tickets per user; beyond it 429 |
| `max-wait-seconds` | 20 | longest wait for a turn (then 503) |
| `summary-max-wait-seconds` | 5 | same for summaries |
| `poll-interval-millis` | 400 (min 100) | owner poll period, +0-25 % jitter |
| `grant-lease-seconds` | 10 | granted but never started -> reclaimed |
| `execution-lease-seconds` | 75 | forced to at least `ai.total-budget-seconds` + 15 |
| `premium-head-start-seconds` | 15 | see above |
| `retention-hours` | 24 | finished tickets are deleted after this |

Worst-case request time = `max-wait-seconds` + `ai.total-budget-seconds` (55) + app work. **Keep that sum below your platform's request limit.**
I did not verify any Vercel limit. Tune `max-concurrent` from your providers' real rate limits (every extra slot raises
provider pressure) and the queue/wait values from observed latency.

## What callers see
| Situation | `AiUnavailableException.Reason` | HTTP (existing handler) |
|---|---|---|
| Queue full / FREE share full / wait expired / interrupted / scheduler DB error | `OVERLOADED` | 503 (same message as BUSY) |
| User already has `max-active-per-user` jobs | `TOO_MANY_REQUESTS` | 429 "You already have requests in progress..." |
| Provider outcomes (unchanged) | BUSY, NOT_CONFIGURED, MISCONFIGURED, FAILED / `AiProviderException` | 503/502/refusal as before |

Fail-closed: if the scheduler tables cannot be reached, requests get 503 (the global limit cannot be enforced). Set
`AI_SCHEDULER_ENABLED=false` to bypass in an emergency.

## Quota
Unchanged: the services reserve one unit before the call and refund once in their existing `catch (RuntimeException)`. The
scheduler never touches quota. Each provider call (including a repair or summary call) is a separate ticket but costs no extra quota.

## Table `ai_job` (migration `db/migrations/004_ai_job_scheduler.sql`)
Columns: id, user_id, plan, feature, capability, priority_boost_seconds, status, owner_instance, enqueued_at, deadline_at,
claimed_at, started_at, lease_expires_at, finished_at, attempts (0/1), outcome. Statuses: QUEUED, GRANTED, RUNNING, COMPLETED,
FAILED, CANCELLED, TIMED_OUT, EXPIRED, REJECTED. Queue wait = `claimed_at - enqueued_at`. Refusals at the door are stored as
`REJECTED` with outcome `QUEUE_FULL`/`USER_LIMIT`. Cleanup: each instance deletes finished rows older than the retention at most every 10 minutes
(batch of 200). Observability is SQL on this table plus WARN logs for rejection, timeout, expiry (no prompt/image content is ever logged).

## Known limits / honest caveats
- A servlet thread blocks while it waits (up to `max-wait-seconds`); a client that disconnects cannot be detected there, so
  its job still runs to completion (as before the scheduler). Bounded by wait + router budget.
- Polling load: each waiting request does ~2 cheap reads per poll while the system is saturated, and a locked dispatch only when
  a slot is free or something expired. Raise `poll-interval-millis` if your database pool is tight.
- If a provider call outlives the execution lease (the lease is kept above the router budget, but a frozen container could still overrun),
  the slot may be re-granted and the global limit can be exceeded briefly by one.
- Per-instance state that remains: provider health/cooldowns (`ProviderHealthTracker`), `RateLimitFilter`, `GeminiKeyPool`.
- Not verified: SQL syntax on a real PostgreSQL, Hibernate mapping/DDL, advisory lock behaviour through your pooler, behaviour with two instances.
