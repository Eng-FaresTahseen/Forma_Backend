# MILESTONE_2A_TO_2B_HANDOFF.md

## 1. Instructions for the next session
Inspect the uploaded source ZIP (`Forma_Backend_Milestone_2A_Source.zip`) first; it is authoritative over these docs.
Implement **only Milestone 2B** (vision, `FOOD_ANALYSIS`, image quota, shared AI priority scheduler). Extend; do not recreate 1/2A.
Do not push, merge or deploy. Do not claim builds/tests ran unless you ran them. Read `FORMA_PROJECT_STATE.md`, `MILESTONE_1_REPORT.md`, `MILESTONE_2A_REPORT.md`, `docs/COACH_API.md`, `docs/AI_PROVIDERS.md`, `docs/DEPLOYMENT.md`.

## 2. Source state
Spring Boot 4.0.0, Java 21 (pom), base package `com.ft.forma`, PostgreSQL (Hibernate `ddl-auto=update`, no migration tool; manual SQL in `db/migrations/001_*, 002_*`).
Verification: Milestone 1 build/tests user-reported OK (72 tests). **2A: nothing runtime-verified** (2 small tests added, never run). The user must run `mvn test` before 2B builds on it.

## 3. 2A classes, tables, endpoints, config
- Entities: `entity/coach/CoachConversation` (table `coach_conversation`), `CoachMessage` (`coach_message`). Repos: `repository/coach/*`.
- Services: `service/CoachConversationService` (orchestration), `CoachConversationStore` (DB, transactions), `CoachPrompts`, extended `CoachContextBuilder`.
- Logic: `logic/StructuredOutputParser`, `logic/StructuredTextRenderer`. DTOs: `CoachDtos`, `CoachData`, `StructuredDtos`, `CoachConversationDtos`.
- Endpoints: see `docs/COACH_API.md` (`/api/coach/chat`, `/usage`, `/conversations...`).
- Config names: `COACH_CONVERSATION_MAX_MESSAGES`, `COACH_SUMMARY_TRIGGER_CHARS`, `COACH_SUMMARY_MAX_OUTPUT_TOKENS`, `COACH_STRUCTURED_MAX_OUTPUT_TOKENS`, `COACH_STRUCTURED_MAX_REPAIRS` (all optional).
- Feature names written to `ai_usage_event.feature` (column limit 32): `COACH_CHAT`, `COACH_SUMMARY`, `COACH_WORKOUT_PLAN`, `COACH_NUTRITION_PLAN`.

## 4. Preserve
Legacy `POST /api/coach/chat` behaviour and `CoachService`/`CoachServiceTest`; ownership via JWT user id only; quota reserve-then-refund; no DB connection held during AI calls; no in-memory shared state (use PostgreSQL, e.g. `FOR UPDATE SKIP LOCKED`); provider env names `GROQ_API`, `OPENROUTER_API`, `GEMINI_API`; plans are never auto-saved.

## 5. How 2B extends the contract without breaking earlier types
- Add `record FoodAnalysisData(...) implements CoachData` to `StructuredDtos`. Do not change `WorkoutPlanData`/`NutritionPlanData`.
- `CoachDtos.ResponseType.FOOD_ANALYSIS` already exists; remove the 400 guard at the top of `CoachConversationService.chat`.
- `StructuredOutputParser`: add a `FOOD_ANALYSIS` branch in `parse` and in `fromJson` (stored `response_type` is a string, 24 chars; no schema change needed). Add a case to `StructuredTextRenderer.render`.
- `AiRequest` needs an image field (bytes/base64 + mime) and `AiCapability.VISION`; route with `AiRouter` vision routes (already modelled, never exercised). Add a request field (e.g. `image`) to the send endpoint(s) as optional; `ChatResponse.type="FOOD_ANALYSIS"`, `data` = FoodAnalysisData, `reply` = readable text.
- Persist image metadata only if needed (the 2A `coach_message` has `payload_json`); add a separate image quota table/counter, not reuse `coach_usage` semantics silently.
- Scheduler must live in PostgreSQL; reuse `FEATURE_*` naming; keep `COACH_SUMMARY` low priority.

## 6. Known issues
`MILESTONE_2A_REPORT.md` section 4 and `MILESTONE_1_REPORT.md` section 7 (soft AI time budget, unverified model names, Java 21 vs 27 images, per-instance cooldown/rate limit).
