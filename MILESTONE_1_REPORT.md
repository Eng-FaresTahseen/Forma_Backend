# Milestone 1 report — Foundation and AI provider infrastructure

## 1. Honest status (read first)
| Gate | Result |
|---|---|
| `mvn test` | **NOT RUN.** Maven Central (`repo.maven.apache.org`) was blocked in the build sandbox and could not be unblocked. |
| `mvn package` / `docker build` | **NOT RUN.** |
| Spring context start, JPA mapping, Jackson-based adapters, Mockito tests | **Written but never compiled or executed.** Expect to fix small compile errors on first build. |
| Pure-Java core (`com.ft.forma.ai.*`: router, routing table, health tracker, capability detector, conversation normaliser) | **Compiled with `javac` (JDK 21) and 35 tests executed: 35 passed.** Caveat: they ran on a tiny stand-in for JUnit (annotation + assertions + reflection runner), not real JUnit/Maven. The test sources use standard JUnit 5 API only. |
| Provider selection / fallback with mocks | Verified by those 35 tests (fake providers, fake clock). |
| Secrets scan | Done by pattern search (Google/Groq/OpenRouter key shapes, private keys): none found; no `.env` in ZIP. |
| Existing functionality | Not re-run (no build). Existing files other than the ones listed in section 3 are byte-identical to the input ZIP. |
| Vercel deployment | **Not verified.** Nothing was deployed or changed. |

First thing to do after unpacking: `mvn -B test` then `mvn -B clean package`.

## 2. Audit findings
- Spring Boot 4.0.0, Java 21 (`pom.xml`), PostgreSQL, JPA `ddl-auto=update`, JWT (jjwt 0.12.6), Jackson 2 held in `JsonSupport`.
- Deployment: `vercel.json` = `{"framework":"container"}` + `Dockerfile` (maven 3.10 / temurin 27 build, temurin 27 JRE, PORT 80). The backend runs as a container on Vercel. Left untouched. Details and risks: `docs/DEPLOYMENT.md`.
- The input ZIP contained only `src/` (pom, Dockerfile, vercel.json were supplied separately and are included here as received).
- Existing AI coach: Gemini only, `CoachService` made the HTTP call itself, `GeminiKeyPool` rotated keys. FREE/PREMIUM via `User.getEffectivePlan()` + `CoachPlans`; daily quotas via `CoachQuotaService` (PostgreSQL upsert); `RateLimitFilter` in memory.
- No user roles exist yet (JWT principal = user id string, no authorities).
- Pre-existing observations, not changed: `spring.jpa.show-sql=true` (noisy in production); `FormaApplicationTests.contextLoads` needs a real `DATABASE_URL`; `RateLimitFilter` is per instance.

## 3. What changed
New package `com.ft.forma.ai` (+ `.provider`, `.config`), see `docs/AI_PROVIDERS.md`:
`AiProvider` (Strategy), `GeminiProvider`/`GroqProvider`/`OpenRouterProvider` (Adapters), `AiRouter`, `RoutingTable`,
`ProviderHealthTracker`, `CapabilityDetector`, `Conversation`, `AiUsageRecorder`, `HttpTransport`, `AiConfig`.
Modified: `CoachService` (now builds a neutral `AiRequest` and calls `AiRouter`; quota/plan code untouched),
`application.properties` (new keys, `GEMINI_API` added in front of old names).
Added: `AiUsageEvent` entity + `AiUsageEventRepository`, `.env.example`, `.gitignore`, `db/migrations/001_ai_usage_event.sql`, docs, tests.
Unchanged: `GeminiKeyPool`, `CoachPlans`, `CoachQuotaService`, `CoachContextBuilder`, controllers, DTOs (API contract unchanged), security, `pom.xml`, `Dockerfile`, `vercel.json`.

## 4. Tests
- `ai/AiRouterTest` (20), `ai/RoutingAndCapabilityTest` (8), `ai/ConversationAndHealthTest` (7): **executed, 35/35 passed** (stand-in runner).
- `ai/provider/ProviderAdaptersTest` (14: Groq, OpenRouter, Gemini against a scripted transport) and `service/CoachServiceTest` (8, Mockito): **written, not run**.
- Pre-existing: `GeminiKeyPoolTest`, `CoachPlansTest`, `LogicTests`, `FormaApplicationTests`: not run.

## 5. Known limitations
- Cooldowns / key-pool rest times / `RateLimitFilter` are per instance (see DEPLOYMENT.md).
- Groq and OpenRouter use a single key each (Gemini keeps its key pool).
- Default model names are not validated against the live vendor APIs; override with `AI_ROUTE_*`.
- Default routing sends FREE users to Groq first whenever `GROQ_API` is set (behaviour change vs. Gemini-only). Override with `AI_ROUTE_FREE_TEXT`.
- Token counts are whatever each vendor reports (0 if absent). Usage rows are written synchronously (one insert per attempt).
- Vision is only identified/routed; no adapter sends images yet. No structured output, admin, support, scheduling.
- Vercel container limits unchecked.
