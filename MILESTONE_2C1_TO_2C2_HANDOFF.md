# MILESTONE_2C1_TO_2C2_HANDOFF.md

## 1. Source state
ZIP `Forma_Backend_Milestone_2C1_Source.zip` = Milestones 1 + 2A + 2B + 2C-1. Spring Boot 4.0.0, Java 21, base package `com.ft.forma`. **Nothing was compiled or run.** The source is authoritative; read it before trusting this file.
Ask the user first (if not done): `mvn -B clean test`, then the "Milestone 2C-1 additions" in `LOCAL_VERIFICATION_CHECKLIST.md`, and report compile errors (likely: `AiJob`, `AiJobRepository`, `PostgresTicketStore`, `AiSchedulerConfig`). If the user reports failures, fix 2C-1 first; do not start 2C-2 on a broken scheduler.

## 2. What exists now (do not recreate)
- `ai/AiGateway` (interface) <- `AiRouter` (unchanged logic) and `ai/scheduler/ScheduledAiGateway` (`@Primary`, wired in `ai/config/AiSchedulerConfig`).
- `ai/scheduler/`: `AiJobStatus`, `AiSchedulerSettings`, `AiJobQueuePolicy`, `TicketStore` (seam), `PostgresTicketStore`.
- `entity/common/AiJob` + `repository/common/AiJobRepository`; migration **`db/migrations/004_ai_job_scheduler.sql`** (001-003 were absent from the ZIP; next free number is **005**).
- `AiUnavailableException.Reason` + `OVERLOADED` (503) and `TOO_MANY_REQUESTS` (429), mapped in `CoachService`, `CoachConversationService`, `FoodAnalysisService`.
- Rule for all future AI features: inject `AiGateway`, never `AiRouter`.
- Docs: `docs/AI_SCHEDULER.md` (design, bounds, caveats). Config names `AI_SCHEDULER_*` in `.env.example`.

## 3. Contracts
No API route or success payload changed. Error additions on AI endpoints: 503 (queue/wait overload), 429 (too many in-flight jobs of one user). Error body shape unchanged (`{"message": ..., "errors": ...}`).
`ai_job` usable for 2C-3 analytics: `plan`, `feature`, `capability`, `status`, `outcome` (`SUCCESS`, `WAIT_EXPIRED`, `LEASE_EXPIRED`, `QUEUE_FULL`, `USER_LIMIT`, `PROVIDER_BLOCKED`, `UNAVAILABLE_<REASON>`, `ERROR`, `CALLER_GONE`), queue wait = `claimed_at - enqueued_at`, rejections = `status='REJECTED'`. Rows are deleted after 24 h by default, so long-range analytics must use `ai_usage_event`, not `ai_job`.

## 4. Unresolved / known issues
Not compiled; SQL and advisory-lock behaviour never executed; multi-instance behaviour unverified; no Vercel limit verified; ledger/handoff mention `docs/COACH_API.md`, `db/migrations/001-003`, earlier reports that were not in the supplied ZIP; `Dockerfile` Java 27 vs pom Java 21; per-instance `RateLimitFilter`/health tracker/key pool remain.

## 5. Next instructions
Run **only** Milestone 2C-2 (`docs/FORMA_MILESTONE_2C2_PROMPT.md`, identical to the user's file): USER/ADMIN roles, safe backfill migration (number **005**), first-admin bootstrap, `/api/admin/**` authorization. Do not rebuild the scheduler; do not add dashboards (2C-3), support (2C-4) or app updates (2C-5). Keep the no-build/no-run constraint from the prompt. Update `FORMA_PROJECT_STATE.md` and produce `MILESTONE_2C2_REPORT.md`, `MILESTONE_2C2_TO_2C3_HANDOFF.md`, the complete ZIP and the 2C-3 prompt.
