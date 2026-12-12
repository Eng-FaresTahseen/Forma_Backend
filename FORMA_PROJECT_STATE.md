# FORMA_PROJECT_STATE.md — cumulative state ledger

The latest source ZIP is authoritative if this ledger and code disagree. Update after every phase.

## Project
- Product: Forma fitness/nutrition app.
- Backend: Spring Boot **4.0.0** (parent POM), Java **21** (`java.version`), PostgreSQL, JWT (jjwt 0.12.6), Hibernate 7.
- Base package: `com.ft.forma`.
- Jackson 2 (`com.fasterxml`) is used by `config/JsonSupport` for server-side JSON; Spring MVC itself uses Jackson 3.
- Deployment: GitHub-connected Vercel container (`vercel.json` = `{"framework":"container"}`); Dockerfile two-stage build, `PORT=80`. Do not push/merge/deploy from Claude.

## Environment variable names (names only)
- Required: `DATABASE_URL`, `JWT_SECRET` (optional `JWT_EXPIRATION_MS`)
- Providers: `GROQ_API`, `OPENROUTER_API`, `GEMINI_API` (legacy fallbacks `GEMINI_API_KEYS`, `GEMINI_API_KEY`)
- Routing/tuning: `AI_ROUTE_{FREE|PREMIUM}_{TEXT|VISION}`, `AI_VISION_MODELS`, `AI_GROQ_FREE_MODEL`, `AI_GROQ_PREMIUM_MODEL`, `AI_OPENROUTER_MODEL`,
  `AI_ATTEMPT_TIMEOUT_SECONDS`, `AI_MAX_CANDIDATE_ATTEMPTS`, `AI_TRANSIENT_RETRIES`, `AI_COOLDOWN_{RATE_LIMIT|AUTH|BAD_REQUEST|TRANSIENT}_SECONDS`, `AI_TOTAL_BUDGET_SECONDS`,
  `GROQ_BASE_URL`, `OPENROUTER_BASE_URL`, `OPENROUTER_REFERER`, `OPENROUTER_TITLE`
- Coach: `COACH_MODEL`, `COACH_PREMIUM_MODEL`, `COACH_THINKING_LEVEL`, `COACH_PREMIUM_THINKING_LEVEL`, `COACH_QUOTA_TIMEZONE`,
  `COACH_FREE_*` / `COACH_PREMIUM_*` (DAILY_MESSAGES, HISTORY_TURNS, MAX_OUTPUT_TOKENS), `COACH_KEY_COOLDOWN_SECONDS`, `COACH_INVALID_KEY_COOLDOWN_SECONDS`
- Reserved for 2C (listed in `.env.example`, unused by code today): `GITHUB_RELEASE_OWNER`, `GITHUB_RELEASE_REPO`, `GITHUB_RELEASE_ASSET_NAME`

## Phase status
| Phase | Status | Source/report/handoff | Notes |
|---|---|---|---|
| Milestone 1 | **COMPLETE** (build/tests user-reported) | `MILESTONE_1_REPORT.md`, `FORMA_MILESTONE_1_TO_2A_HANDOFF.md` | User reported 72 tests passed, Maven package OK, Docker image built. Static count: 72 `@Test`. |
| 2A | **IMPLEMENTED (static only, NOT runtime-verified)** | `MILESTONE_2A_REPORT.md`, `MILESTONE_2A_TO_2B_HANDOFF.md`, `docs/COACH_API.md` | Conversations, summaries, topic context, WORKOUT_PLAN/NUTRITION_PLAN. User must run `mvn test` and the checklist. |
| 2B | **IMPLEMENTED except the scheduler (not Maven-verified)** | `MILESTONE_2B_REPORT.md`, `MILESTONE_2B_TO_2C_HANDOFF.md` | Vision layer, `POST /api/coach/food-analysis`, `FoodAnalysisData`, image quota, docs done. **Shared Premium-priority scheduler (2B spec section 6) NOT built** (the Part 2 handoff put it out of scope). |
| 2C | NOT STARTED | — | USER/ADMIN, dashboard/analytics, manual Pro subscriptions, support tickets, GitHub Releases updates. |

## Exact implementation state (Milestone 1, implemented)
- `ai/` neutral layer: `AiRequest(systemPrompt, messages, maxOutputTokens, thinkingLevel, capability)`, `AiResponse`, `AiMessage(role USER|ASSISTANT, text)`, `AiCapability{TEXT,VISION}`, `FailureKind{RATE_LIMITED,AUTH,TRANSIENT,BAD_REQUEST,BLOCKED,INVALID_RESPONSE}`, `ModelSpec`, `AiProviderType{GROQ,OPENROUTER,GEMINI}`.
- `ai/AiRouter` — `generate(CallContext(userId, plan, feature), AiRequest)`, `hasConfiguredProvider(plan, capability)`, `plannedOrder(...)`. Throws `AiProviderException` only for BLOCKED; otherwise `AiUnavailableException{NOT_CONFIGURED,BUSY,MISCONFIGURED,FAILED}`.
- `ai/RoutingTable`, `ai/CapabilityDetector`, `ai/ProviderHealthTracker` (in memory), `ai/Conversation.normalize`.
- Adapters in `ai/provider/`; `HttpTransport` seam; beans in `ai/config/AiConfig`.
- Usage: one `ai_usage_event` row per attempt via `JpaAiUsageRecorder`; feature name currently `COACH_CHAT` (length limit 32).
- `CoachService.chat(userId, message, history)` -> reserve quota -> `ask(...)` -> refund on exception.
- Planned, NOT implemented: image requests, structured outputs, persisted conversations, scheduler, roles, admin.

## API contracts (unchanged by Milestone 1)
| Method/path | Auth | Request | Response |
|---|---|---|---|
| `POST /api/coach/chat` | JWT | `ChatRequest{message<=2000, history<=20 of ChatTurn{role user|coach, text<=2000}}` | `ChatResponse{reply, plan, remaining, dailyLimit}`; 429 limit, 503 busy/unavailable, 502 failed |
| `GET /api/coach/usage` | JWT | — | `UsageResponse{plan, remaining, dailyLimit}` |
Security: everything except `POST /api/auth/{signup,login,logout,refresh}` and `GET /` needs a JWT. `RateLimitFilter` (in memory, per instance): chat 20/min per user.

## Database and migrations
- Hibernate `ddl-auto=update` manages the schema; no Flyway/Liquibase.
- Tables relevant to AI: `coach_usage` (unique user_id+usage_date, native upsert), `ai_usage_event` (3 indexes, no FKs).
- Manual SQL: `db/migrations/001_ai_usage_event.sql` (idempotent). Plan: new migrations are numbered `00N_*.sql` and mirror the entities.
- `User.subscription_plan` (string) + `getEffectivePlan()` map to `UserPlan{FREE,PREMIUM}`.

## Tests/builds
| Check | Result | Notes |
|---|---|---|
| Maven tests | Milestone 1: user-reported 72 passed. 2A: NOT RUN (74+ tests expected incl. 2 new classes) | Claude did not run them. |
| Maven package | User-reported OK | |
| Docker build | User-reported OK | |
| Live providers / database | NOT RUN | |

## Known issues / assumptions
See `MILESTONE_1_REPORT.md` section 7 (soft time budget, unverified model names, Java 21 vs 27 images, empty env var gotcha, per-instance cooldowns, Hibernate-managed schema).

## Milestone 2A state (implemented, static only)
- New tables: `coach_conversation` (user_id, title, archived, summary, summary_through_seq, last_seq, message_count, timestamps), `coach_message` (conversation_id, seq, role user|coach, response_type, content, payload_json, client_message_id, reply_to_seq). SQL: `db/migrations/002_coach_conversations.sql`.
- Classes: `entity/coach/*`, `repository/coach/*`, `service/CoachConversationService`, `CoachConversationStore`, `CoachPrompts`, `CoachContextBuilder` (topics), `logic/StructuredOutputParser`, `StructuredTextRenderer`, DTOs `CoachDtos` (ResponseType, ChatRequest/ChatResponse extended), `CoachData`, `StructuredDtos`, `CoachConversationDtos`.
- Endpoints (all JWT): `POST /api/coach/chat` (legacy + optional conversationId/responseType/clientMessageId), `GET /api/coach/usage`, `POST|GET /api/coach/conversations`, `GET /conversations/{id}`, `GET|POST /conversations/{id}/messages`, `POST /conversations/{id}/archive|unarchive`, `DELETE /conversations/{id}`. Contract: `docs/COACH_API.md`.
- Config (optional): `COACH_CONVERSATION_MAX_MESSAGES`, `COACH_SUMMARY_TRIGGER_CHARS`, `COACH_SUMMARY_MAX_OUTPUT_TOKENS`, `COACH_STRUCTURED_MAX_OUTPUT_TOKENS`, `COACH_STRUCTURED_MAX_REPAIRS`.
- Tests added (never run): `StructuredOutputParserTest`, `CoachContextTopicsTest`. Existing 72 tests untouched.

## Next phase
2B. Extend `AiRequest` (image), `StructuredDtos` (`FoodAnalysisData`), `CoachConversationService`, the parser/renderer. See `MILESTONE_2A_TO_2B_HANDOFF.md`. Do not recreate 1/2A.


## Milestone 2B part 1 (implemented, partly checked)
- `ai/ImageInput`, `AiRequest.images` (+`withImages`), vision-only filter in `AiRouter`, image serialisation in `GeminiProvider` / `OpenAiCompatibleProvider`, `logic/ImageValidator` + `ImageRejectedException`, `ImageValidator` bean, props `coach.image.max-bytes|free.daily|premium.daily` (env `COACH_IMAGE_MAX_BYTES`, `COACH_IMAGE_FREE_DAILY`, `COACH_IMAGE_PREMIUM_DAILY`).
- New tests: `ImageValidatorTest`, `VisionRequestTest`, `VisionAdaptersTest`. Run only with a stand-in runner (67 ai/validator tests pass); Maven NOT RUN.
- Remaining: see `MILESTONE_2B_PART2_HANDOFF.md`.


## Milestone 2B final (implemented, partly checked)
- New: `dto/StructuredDtos.FoodAnalysisData` (+ `FoodAnalysisItemData`, `FoodTotalsData`), `dto/FoodAnalysisDtos` (`FoodAnalysisResponse`, `ImageUsageResponse`), parser/renderer FOOD_ANALYSIS branches,
  `CoachPrompts.FOOD_ANALYSIS_SYSTEM`, `entity/common/ImageUsage`, `repository/common/ImageUsageRepository` (atomic conditional reserve), `service/ImageQuotaService`, `service/FoodAnalysisService`,
  `db/migrations/003_image_usage.sql`, multipart limits in `application.properties`, `MaxUploadSizeExceededException` -> 413, `RateLimitFilter` rule 5/min.
- Endpoints (JWT): `POST /api/coach/food-analysis` (multipart `image` + optional `note`), `GET /api/coach/food-analysis/usage`. Contract: `docs/COACH_API.md`.
- Gemini image part is now `inline_data{mime_type,data}` (snake_case, per Google's REST docs read Dec 2026). Model IDs are NOT live-verified.
- Env names added: `COACH_IMAGE_MAX_BYTES`, `COACH_IMAGE_MAX_REQUEST_BYTES`, `COACH_IMAGE_FREE_DAILY`, `COACH_IMAGE_PREMIUM_DAILY` (and the existing `AI_VISION_MODELS`, `AI_ROUTE_*_VISION`).
- Usage feature `FOOD_IMAGE_ANALYSIS`. Images are never stored; no `NutritionLog` is created.
- Verification: Maven/Docker/DB/providers NOT RUN. Sandbox-only run of the new tests + Part 1 tests with JUnit 5 and Mockito 2.23 against Spring stubs: 91 passed. This is NOT `mvn test`.
- Remaining before 2C: the scheduler (see `MILESTONE_2B_TO_2C_HANDOFF.md`).
