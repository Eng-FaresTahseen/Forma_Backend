# MILESTONE 2C-1 REPORT - shared PostgreSQL-backed AI scheduler

**Verification status: `NOT RUN - explicitly skipped at the user's request`** for Maven compile/test/package, Docker build, PostgreSQL, Spring context startup, provider calls and Vercel.
Nothing here is known to compile. Work done: source inspection, writing code, a brace/unused-import sanity script, and a manual line-by-line read of the new files and tests.

## 1. What I found in the supplied ZIP (source is authoritative)
- Scheduler confirmed **missing**: no queue, semaphore or priority code existed. All four AI call sites called `AiRouter.generate` directly:
  `CoachService.ask`, `CoachConversationService.callRouter` (chat, WORKOUT_PLAN, NUTRITION_PLAN and their repair loop), `CoachConversationService.maybeSummarize`, `FoodAnalysisService.callRouter` (analysis + text repair). `hasConfiguredProvider` is also called by the three services.
- None of the three services is `@Transactional`; quota is reserved before the call and refunded in an outer `catch (RuntimeException)`. Kept.
- Schema is managed by Hibernate `ddl-auto=update` plus hand-written `db/migrations/NNN_*.sql`.
- **Discrepancies with the handoff/ledger:** the ZIP has no `db/migrations/` (001-003 are referenced but absent), no `docs/` (so no `COACH_API.md`/`AI_PROVIDERS.md`), no `MILESTONE_*_REPORT.md`, no Maven wrapper. I did not recreate them. `Dockerfile` still pins Java 27 images vs Java 21 in `pom.xml` (unchanged, as before).

## 2. Design decision (and why)
Requests keep their `AiRequest` in the JVM that serves them, so the DB row is a **coordination ticket**, not a transferable job.
- Only the **owner** (the instance that created the ticket) ever executes it. Any instance may *grant* a slot to any ticket (a state change); the owner notices on its next poll.
- Global concurrency and ordering are decided in PostgreSQL inside one short transaction guarded by a transaction-level advisory lock (`pg_advisory_xact_lock`; poll uses `pg_try_advisory_xact_lock`). SKIP LOCKED alone cannot make "at most N running" race-free, so it is used only to avoid blocking on rows an owner is cancelling.
- A ticket whose owner vanishes is **never requeued** (nobody else has the prompt). `GRANTED` leases (10 s) and `RUNNING` leases (75 s, forced above `ai.total-budget-seconds`+15) expire into `EXPIRED`; waiting tickets expire into `TIMED_OUT` at the caller deadline.
- Synchronous bounded wait kept (no API change): the 2B handoff states chat/photo calls fit within ~55 s (router budget); the scheduler adds at most `max-wait-seconds` (20) before that. I verified no Vercel limit; the doc tells you to keep `max-wait + total-budget` under your platform limit.
- No Redis/Upstash/new dependency; `TransactionTemplate` is built from the existing `PlatformTransactionManager`.

## 3. Files
**Created (main):** `ai/AiGateway.java`, `ai/scheduler/{AiJobStatus, AiSchedulerSettings, AiJobQueuePolicy, TicketStore, PostgresTicketStore, ScheduledAiGateway}.java`, `ai/config/AiSchedulerConfig.java`, `entity/common/AiJob.java`, `repository/common/AiJobRepository.java`, `db/migrations/004_ai_job_scheduler.sql`, `docs/AI_SCHEDULER.md`.
**Modified (main):** `ai/AiRouter.java` (implements `AiGateway`, `@Override` only), `ai/AiUnavailableException.java` (+`OVERLOADED`, `TOO_MANY_REQUESTS`), `service/CoachService.java`, `service/CoachConversationService.java`, `service/FoodAnalysisService.java` (inject `AiGateway`, map new reasons), `resources/application.properties`, `.env.example`.
**Created (tests, not run):** `ai/scheduler/{AiJobQueuePolicyTest, ScheduledAiGatewayTest, FakeTicketStore}.java`, `service/SchedulerFailureMappingTest.java`. No existing test was edited (they compile because `AiRouter` is an `AiGateway`).
**Docs/state:** `LOCAL_VERIFICATION_CHECKLIST.md` (2C-1 section), `FORMA_PROJECT_STATE.md`, this report, `MILESTONE_2C1_TO_2C2_HANDOFF.md`, `docs/FORMA_MILESTONE_2C2_PROMPT.md`.

## 4. Requirement check
| Requirement | How it is met | Verified |
|---|---|---|
| One boundary for every AI op | `AiGateway`; services inject it; `@Primary ScheduledAiGateway` | static |
| Premium priority + Free fairness | `AiJobQueuePolicy` (head start 15 s + equal aging), same for all features; `max-free-queue-depth` keeps queue room for Premium | policy tests written, not run |
| Bounded queue/wait/in-flight/leases/poll | settings above; rejections are 503/429 via existing error shape | static |
| Never wait forever / spin | deadline loop, jittered poll >= 100 ms, interrupt handling | static |
| Release on every terminal path | finally-block `abandon`/`finish`; lease expiry as safety net | gateway tests written, not run |
| Quota exactly once | scheduler never touches quota; existing refund-once catch blocks; tests assert one refund per failure | tests written, not run |
| Multi-instance | PostgreSQL advisory lock + conditional UPDATEs, DB clock | **not verified** (needs 2 instances) |
| No payload persisted | `ai_job` has no prompt/image/answer columns | static |
| Stale claim / cleanup / retention | `expireLeases`, `expireWaiting`, `deleteFinishedOlderThan` (24 h, batch 200, every 10 min per instance) | not verified |
| Idempotent migration, entity matches | `004_...sql` mirrors `AiJob` (columns, 3 indexes, status + numeric checks) | static |

## 5. API / behaviour changes
No route, request or success-response change. New error outcomes on AI endpoints: **503** (queue full, FREE share full, wait expired, scheduler DB error) with the existing "busy" message; **429** "You already have requests in progress..." when a user has `max-active-per-user` jobs. Messages for summaries are never shown (summary failure is logged and ignored, as before).

## 6. Risks and limitations
- **Not compiled.** Most likely compile/startup spots: `AiJob` (`org.hibernate.annotations.Check(constraints=...)`), `AiJobRepository` native queries and `int`/`boolean` scalar returns, `PostgresTicketStore` lambdas, bean wiring (`AiGateway` has two beans, `@Primary` selects the scheduler).
- Native SQL (`FOR UPDATE SKIP LOCKED`, advisory lock, `CAST(... AS double precision) * INTERVAL '1 second'`, `EXTRACT(EPOCH ...)`) was written from PostgreSQL knowledge and **never executed**.
- The advisory-lock approach assumes the connection pool/pooler honours transaction-scoped locks (true for transaction pooling); not verified against your Supabase setup.
- Servlet threads block while waiting; disconnects are undetectable there (job still runs). A frozen container that overruns the execution lease can briefly allow one extra concurrent call.
- Polling load grows with queue depth (cheap reads while saturated). Defaults are guesses; tune `AI_SCHEDULER_*`.
- Fake-store tests prove gateway logic only, not SQL or cross-process atomicity (use the checklist).
- Repair calls and summaries take their own ticket (a Free user's repair may wait again); documented.

## 7. Delivered ZIP
`Forma_Backend_Milestone_2C1_Source.zip` - full project (pom.xml, Dockerfile, Dockerfile.vercel, vercel.json, .env.example, db/, docs/, src/, ledger, handoffs, checklist, report). Excludes `.env`, `.git`, `target`, caches. File list: see section 8 (generated at packaging time).

## 8. ZIP contents (179 files)
Top level: Dockerfile.vercel, pom.xml, vercel.json, Dockerfile, MILESTONE_2B_TO_2C_HANDOFF.md, MILESTONE_2C1_REPORT.md, .env.example, MILESTONE_2C1_TO_2C2_HANDOFF.md, FORMA_PROJECT_STATE.md, LOCAL_VERIFICATION_CHECKLIST.md

New/changed-for-2C-1 entries included:
- src/test/java/com/ft/forma/ai/scheduler/FakeTicketStore.java
- src/test/java/com/ft/forma/ai/scheduler/ScheduledAiGatewayTest.java
- src/test/java/com/ft/forma/ai/scheduler/AiJobQueuePolicyTest.java
- src/test/java/com/ft/forma/service/SchedulerFailureMappingTest.java
- src/main/java/com/ft/forma/ai/config/AiSchedulerConfig.java
- src/main/java/com/ft/forma/ai/scheduler/TicketStore.java
- src/main/java/com/ft/forma/ai/scheduler/ScheduledAiGateway.java
- src/main/java/com/ft/forma/ai/scheduler/PostgresTicketStore.java
- src/main/java/com/ft/forma/ai/scheduler/AiSchedulerSettings.java
- src/main/java/com/ft/forma/ai/scheduler/AiJobQueuePolicy.java
- src/main/java/com/ft/forma/ai/scheduler/AiJobStatus.java
- src/main/java/com/ft/forma/ai/AiGateway.java
- src/main/java/com/ft/forma/repository/common/AiJobRepository.java
- src/main/java/com/ft/forma/entity/common/AiJob.java
- MILESTONE_2C1_REPORT.md
- MILESTONE_2C1_TO_2C2_HANDOFF.md
- db/migrations/004_ai_job_scheduler.sql
- docs/FORMA_MILESTONE_2C2_PROMPT.md
- docs/AI_SCHEDULER.md

All other entries are the unchanged Milestone 1/2A/2B sources, tests, `pom.xml`, `Dockerfile`, `Dockerfile.vercel`, `vercel.json`, `.env.example`, `src/main/resources/application.properties` (modified), `FORMA_PROJECT_STATE.md` and `LOCAL_VERIFICATION_CHECKLIST.md` (both updated).
