# Milestone 2B - final report (Part 1 + Part 2)

Status: **2B implemented, with one spec item NOT built: the shared Premium-priority AI scheduler** (section 6 of `FORMA_MILESTONE_2B_PROMPT.md`).
`MILESTONE_2B_PART2_HANDOFF.md` listed "scheduler/queue" as out of scope for this session, so it was left out and is carried forward explicitly.
Nothing was run against Maven, Docker, PostgreSQL or a live provider.

## What exists (inspected source)
| Spec item | Where |
|---|---|
| Vision-capable provider-neutral request (Part 1) | `ai/ImageInput`, `ai/AiRequest.withImages`, vision-only routing in `ai/AiRouter`, Gemini/OpenAI-compatible serialisation |
| Upload validation by real bytes, size, MIME+extension | `logic/ImageValidator` |
| `POST /api/coach/food-analysis` | `controller/CoachController.foodAnalysis` -> `service/FoodAnalysisService.analyze` |
| `FOOD_ANALYSIS` structured response | `StructuredDtos.FoodAnalysisData`; `StructuredOutputParser` (bounds, empty items rejected, server-computed totals, requires assumptions/uncertainties); `StructuredTextRenderer` ("estimate, not a measurement") |
| Premium-only, plan from DB | `User.getEffectivePlan()`; FREE limit 0 -> 403 |
| Separate daily image quota, atomic reserve, refund | `ImageUsage`, `ImageUsageRepository.reserve` (`INSERT .. ON CONFLICT .. DO UPDATE .. WHERE usage_count < :limit`), `ImageQuotaService`, `003_image_usage.sql` |
| Fallback counts once; invalid file costs nothing; refund once on any failure | `FoodAnalysisService.analyze` order: plan -> note -> image -> vision configured -> reserve -> generate -> refund on exception |
| Repair without extra quota | text-only repair call (photo not re-sent), max `COACH_STRUCTURED_MAX_REPAIRS` |
| Usage tracking | feature `FOOD_IMAGE_ANALYSIS`, capability VISION via the router; no image data in logs (only size/type) |
| Size limits / safe errors | multipart limits (3 MB file / 3.3 MB request, below Vercel's 4.5 MB), 413 handler, `RateLimitFilter` 5/min |
| Not stored, no auto `NutritionLog` | memory only, `file-size-threshold=4MB` (no temp file) |
| Docs | `docs/COACH_API.md`, `docs/DEPLOYMENT.md`, `docs/AI_PROVIDERS.md`, `.env.example`, `LOCAL_VERIFICATION_CHECKLIST.md` |

## Changes to Part 1 code
- Gemini image part switched from `inlineData{mimeType}` to `inline_data{mime_type}`: Google's current REST example (read Dec 2026) uses snake_case and does not say camelCase is accepted over REST. `VisionAdaptersTest` updated.
- `CoachConversationService` keeps its FOOD_ANALYSIS guard on purpose (a text chat has no image); message now points to the new endpoint. `CoachDtos.ResponseType` comment updated.

## Decisions to know about
- Response type: new `FoodAnalysisResponse` (reply, plan, remaining, dailyLimit, type, data) - same field names as `ChatResponse` but without conversation ids; `remaining`/`dailyLimit` are the IMAGE quota.
- Not persisted into conversations (kept simple, as the handoff suggested).
- `confidence` is optional and labelled the model's rough self-rating, not a calibrated probability.
- Totals are computed by the server; the model's own totals are ignored.
- Sync only (no job/polling): a photo call is bounded by `AI_TOTAL_BUDGET_SECONDS` (55 s). Not verified against your Vercel function duration.

## NOT done / risks
1. **Scheduler** (DB-backed priority queue with aging, SKIP LOCKED, bounded wait, stale-job cleanup) for chat, summaries and photo analysis: not started. Design notes are in `MILESTONE_2B_TO_2C_HANDOFF.md`.
2. Vision model IDs are from provider docs, not live calls; OpenRouter's vision list was not checked. `CapabilityDetector` does not match Groq's Qwen model: configure `AI_VISION_MODELS`.
3. `ImageValidator` checks magic bytes only; a corrupt but correctly-headed file reaches the provider, fails, and is refunded.
4. The concurrency unit test uses an in-memory fake; the SQL `ON CONFLICT .. WHERE` behaviour is only proven by checklist item 8 on real PostgreSQL.
5. Per-instance state from Milestone 1 (health cooldowns, `RateLimitFilter`) is unchanged.

## Verification - what actually ran
| Check | Result |
|---|---|
| `mvn test` / `mvn package` / `docker build` | **NOT RUN** (Maven Central unreachable from the sandbox; `repo.maven.apache.org` does not resolve) |
| Live providers / database | **NOT RUN** |
| Sandbox-only partial run | `javac` of the AI layer, logic, new services and tests against hand-written Spring/Jakarta stubs; JUnit 5.10 + Mockito 2.23 (distro packages). **91 tests passed, 0 failed**: Part 1's 67 + `FoodAnalysisParserTest` 8 + `ImageQuotaServiceTest` 4 + `FoodAnalysisServiceTest` 12. For this run only, `AiRouter` was compiled non-final (old Mockito cannot mock finals on Java 21); the shipped class is unchanged. Not run: 2A tests, Spring context test, controller, entity/repository, `GlobalExceptionHandler`, `RateLimitFilter`, `AiConfig`. |

Run `mvn -B clean test` first; 2A and 2B have never been compiled with the real libraries.
