# MILESTONE_2B_TO_2C_HANDOFF.md

## 1. Exact source state
- ZIP: `Forma_Backend_Milestone_2B_Source.zip` (Milestone 1 + 2A + 2B). Spring Boot 4.0.0, Java 21, base package `com.ft.forma`. No git commit given.
- The source is authoritative; inspect it before trusting this file.

## 2. Completed in 2B (implemented, not Maven-verified)
Vision requests, food photo analysis endpoint, `FOOD_ANALYSIS` contract, separate image quota. See `MILESTONE_2B_REPORT.md` for the table of files.
**Not completed: the shared Premium-priority AI scheduler** (2B spec section 6). Do it first (call it 2B Part 3) before 2C, or explicitly re-plan.

## 3. API contracts
- `POST /api/coach/food-analysis` multipart (`image` required, `note` <=300 optional), JWT, Premium only -> `FoodAnalysisResponse{reply, plan, remaining, dailyLimit, type:"FOOD_ANALYSIS", data:FoodAnalysisData}`.
- `GET /api/coach/food-analysis/usage` -> `{plan, remaining, dailyLimit}`.
- Errors: 400 bad image/note, 401, 403 FREE, 413 too large, 415, 422 content block, 429 quota or 5/min, 502, 503. Details: `docs/COACH_API.md`.
- `FoodAnalysisData{summary, items[FoodAnalysisItemData{name, portionDescription, portionAmount, portionUnit, caloriesKcal, proteinG, carbsG, fatG}], totals{caloriesKcal, proteinG, carbsG, fatG}, assumptions[], uncertainties[], confidence?, isEstimate=true}`.
- Vision payload DTO: `ai/ImageInput(byte[] bytes, String mediaType)` (jpeg/png/webp) inside `AiRequest(systemPrompt, messages, maxOutputTokens, thinkingLevel, capability, images)`; build with `AiRequest.withImages(...)`.

## 4. Database / configuration
- Table `image_usage(id, user_id, usage_date, usage_count)` unique (user_id, usage_date); `db/migrations/003_image_usage.sql`.
- Env names: `COACH_IMAGE_MAX_BYTES` (3000000), `COACH_IMAGE_MAX_REQUEST_BYTES` (3300000), `COACH_IMAGE_FREE_DAILY` (0), `COACH_IMAGE_PREMIUM_DAILY` (5), `AI_VISION_MODELS`, `AI_ROUTE_{FREE|PREMIUM}_VISION`, `COACH_QUOTA_TIMEZONE`.
- Supported providers for images: Gemini (`inline_data`), Groq and OpenRouter (`image_url` data URL). Model IDs seen in provider docs (not live-verified): Gemini `gemini-3.8-flash`, Groq `qwen/qwen3.8-27b`. Evidence and caveats: `docs/AI_PROVIDERS.md`.

## 5. Architecture to preserve (and the seam for the scheduler / 2C)
Every AI call goes through `AiRouter.generate(CallContext(userId, plan, feature), AiRequest)` from exactly these methods - wrap these, do not add new direct calls:
| Feature | Method | AI call site |
|---|---|---|
| `COACH_CHAT` (legacy) | `CoachService.chat` -> `ask` | `CoachService.ask` |
| `COACH_CHAT`, `COACH_WORKOUT_PLAN`, `COACH_NUTRITION_PLAN` | `CoachConversationService.chat` | private `callRouter` (via `generate`) |
| `COACH_SUMMARY` | `CoachConversationService.maybeSummarize` | `ai.generate` inside it |
| `FOOD_IMAGE_ANALYSIS` | `FoodAnalysisService.analyze` | private `callRouter` |
Quota: reserve before the call, refund once on any failure; none of these services is `@Transactional` (no DB connection is held during an AI call) - keep it so.
Suggested scheduler design (not built): table `ai_job(id, user_id, plan, feature, priority, enqueued_at, status, claimed_at, claimed_by, attempts, result/error refs)`; claim with `SELECT .. WHERE status='QUEUED' ORDER BY (priority + aging) FOR UPDATE SKIP LOCKED LIMIT 1` in a short transaction, release, run the provider call, write the result in a second transaction; bounded queue depth, bounded wait (return 503/429 beyond it), stale-claim reaper. Decide sync-bounded-wait vs job id + polling; photo and chat calls already fit inside ~55 s, so bounded sync waiting keeps `/chat` compatible. Do not rely on JVM memory (several Vercel instances).

## 6. Static review and verification status
- `mvn test`, `mvn package`, `docker build`: NOT RUN. Live provider and database calls: NOT RUN.
- Sandbox-only run (stubs, JUnit 5, Mockito 2.23): 91 tests passed (details in `MILESTONE_2B_REPORT.md`). Not a substitute for Maven.
- Not run at all: 2A tests, Spring context, controller/entity/repository, exception handler, rate-limit filter, `AiConfig`.

## 7. Known issues
Scheduler missing; vision model IDs unverified live; OpenRouter vision models unchecked; magic-byte validation only; per-instance rate limit/health state; `Dockerfile` pins Java 27 images while `pom.xml` is Java 21 (unchanged, worked before).

## 8. Next phase
Ask the user to run `mvn -B clean test` and the checklist first. Then: scheduler (above), then 2C (USER/ADMIN, dashboard/analytics, manual Pro subscriptions, support tickets, GitHub Releases updates). Do not recreate completed work.
