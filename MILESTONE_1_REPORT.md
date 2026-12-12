# Milestone 1 report — multi-provider AI layer

Status: **complete (code + docs + migration + handoff)**. Build/test status is user-reported, see section 6.

## 1. Goal
Replace the Gemini-only AI coach with a provider layer (Groq, OpenRouter, Gemini) that picks a model
per plan and capability, falls back on failure, and records usage — without changing the public API.

## 2. What was delivered (verified present in the source ZIP)
| Area | Files (`com.ft.forma...`) |
|---|---|
| Neutral contracts | `ai/AiRequest`, `AiResponse`, `AiMessage`, `AiCapability` (TEXT, VISION), `FailureKind`, `AiProviderException`, `AiUnavailableException`, `ModelSpec`, `AiProviderType` |
| Strategy + adapters | `ai/AiProvider`; `ai/provider/GeminiProvider`, `OpenAiCompatibleProvider` -> `GroqProvider`, `OpenRouterProvider`; `HttpTransport` seam + `JdkHttpTransport` |
| Routing | `ai/RoutingTable` (plan x capability -> ordered `provider:model`), `ai/CapabilityDetector` (heuristic + `AI_VISION_MODELS`) |
| Fallback / health | `ai/AiRouter` (pure logic, injectable `Clock`), `ai/ProviderHealthTracker` (in-memory cooldowns) |
| Conversation rules | `ai/Conversation` (trim, start with user, alternate roles) |
| Usage tracking | `ai/AiUsageRecorder`, `ai/config/JpaAiUsageRecorder`, `entity/common/AiUsageEvent`, `repository/common/AiUsageEventRepository` (`summarySince`) |
| Wiring | `ai/config/AiConfig` |
| Business layer | `service/CoachService` now builds an `AiRequest` and calls `AiRouter`; no vendor details left in it |
| Kept | `service/GeminiKeyPool`, `CoachPlans`, `CoachQuotaService`, `CoachContextBuilder`, `controller/CoachController` |
| Config/docs | `application.properties` (`ai.*`), `.env.example`, `docs/AI_PROVIDERS.md`, `docs/DEPLOYMENT.md`, `db/migrations/001_ai_usage_event.sql` |

Not touched by Milestone 1: `Dockerfile`, `vercel.json`, `pom.xml`, security config, other features.

## 3. API compatibility
`POST /api/coach/chat` (`ChatRequest{message, history}` -> `ChatResponse{reply, plan, remaining, dailyLimit}`)
and `GET /api/coach/usage` (`UsageResponse{plan, remaining, dailyLimit}`) are unchanged.
Errors: 429 daily limit, 503 busy / not available, 502 could not answer.

## 4. Database
New table `ai_usage_event` (created by Hibernate `ddl-auto=update`; manual SQL in `db/migrations/001_ai_usage_event.sql`).
No foreign keys. No Flyway/Liquibase exists in the project.

## 5. Decisions worth preserving
- One quota unit is reserved before the AI call and refunded on any failure (`CoachQuotaService`, PostgreSQL).
- Router never sleeps; one immediate retry for TRANSIENT; resting models are tried last, not skipped.
- `BLOCKED` stops the chain and the coach returns a friendly refusal (HTTP 200).
- Provider cooldowns and `RateLimitFilter` are per instance (in memory). Shared state must go in PostgreSQL.
- Usage-write failures are swallowed; they never break an answer.
- Vision is modelled (capability, routes, detector) but **no image request exists yet** (`AiRequest` has no image field).

## 6. Verification status
| Check | Result |
|---|---|
| `mvn test` | User-reported: 72 tests passed. Static count in the ZIP: 72 `@Test` methods (matches). Not re-run by Claude. |
| `mvn package` | User-reported: succeeded. Not re-run by Claude. |
| Docker build | User-reported: image built. Not re-run by Claude. |
| Live provider calls / live DB | NOT RUN by Claude. |
| Vercel runtime limits | NOT CHECKED. |

## 7. Known issues (carry into Milestone 2)
1. **Time budget is soft, not hard.** `AI_TOTAL_BUDGET_SECONDS` (55) is checked only *between* attempts.
   `GeminiProvider` may try up to 3 keys x `AI_ATTEMPT_TIMEOUT_SECONDS` (20 s) inside one call, and a new
   candidate can start just under the deadline, so a worst-case request can run longer than 55 s
   (roughly 60 s for one Gemini call, more across candidates). Fix idea for 2A/2B: pass the remaining
   budget into `AiProvider.generate` and use `min(timeout, remaining)`. Confirm Vercel's real limit first.
2. **Model names are defaults, not verified** against live vendor consoles (e.g. `gemini-3.5-flash-lite`).
   A wrong name shows up as `BAD_REQUEST` rows in `ai_usage_event` and a 5-minute rest for that model.
3. **Toolchain mismatch:** `pom.xml` `java.version` = 21, Dockerfile uses `maven:3.10-eclipse-temurin-27` /
   `eclipse-temurin:27-jre`. It built for the owner, so it was left alone; re-check the image tags if a build ever fails.
4. **Empty env vars:** `GEMINI_API=` (defined but empty) blocks the `GEMINI_API_KEYS` fallback. Delete empty variables.
5. **Usage rows are written synchronously** in the request thread (one insert per attempt). Fine at current scale.
6. `hasConfiguredProvider` is evaluated per capability only; a plan with no vision-capable keyed model gets NOT_CONFIGURED for VISION.
7. Schema is managed by Hibernate `update`; there is no migration tool.
8. The original upload contained `_env.example` (renamed here to `.env.example`) and a duplicate `Dockerfile.vercel`
   (byte-identical to `Dockerfile` apart from CRLF line endings); the duplicate is not in the clean ZIP.
   Note `.env.example` already lists `GITHUB_RELEASE_*` names that are used only from Milestone 2C.

## 8. Next
Milestone 2A (see `FORMA_MILESTONE_1_TO_2A_HANDOFF.md`). Extend the code above; do not recreate it.
