# FORMA_MILESTONE_1_TO_2A_HANDOFF.md

## 1. Exact source state
- ZIP: `Forma_Backend_Milestone_1_Complete.zip`. Git commit: not provided.
- Spring Boot 4.0.0, Java 21 (pom), base package `com.ft.forma`.

## 2. Completed in this phase
Provider layer, router, routing table, capability detection, usage log, CoachService integration (paths in `MILESTONE_1_REPORT.md` section 2). Vision is modelled but there is no image request yet.

## 3. API contracts
`POST /api/coach/chat` and `GET /api/coach/usage`, unchanged (see `FORMA_PROJECT_STATE.md`).

## 4. Database/configuration
Table `ai_usage_event` (+ existing `coach_usage`). Env names in `FORMA_PROJECT_STATE.md` / `.env.example`. Never include values.

## 5. Architecture decisions to preserve
- Business code talks only to `AiRouter` with an `AiRequest`; vendor details stay in `ai/provider/*`.
- Quota: reserve before the call, refund on failure; no DB connection held during the AI call (`CoachService` is not `@Transactional`).
- No sleeping inside requests; no process-local queue as shared state (use PostgreSQL, e.g. `FOR UPDATE SKIP LOCKED`).
- Provider env names exactly `GROQ_API`, `OPENROUTER_API`, `GEMINI_API`.

## 6. Verification status
Tests/build/Docker: user-reported pass; not run by Claude. Live providers/DB: NOT RUN.

## 7. Known issues
See `MILESTONE_1_REPORT.md` section 7. Most relevant to 2A: the soft time budget (extra summary calls add latency) and the 32-char `feature` column.

## 8. Next phase instructions
Do 2A only. Inspect the source rather than trusting these docs. Extend, do not recreate. Preserve the stateless `history` path.
