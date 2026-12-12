# Local verification checklist — Milestone 1 (run by you)

1. `mvn -B clean test` — expect 72 tests, 0 failures (you already reported this; repeat after any edit).
2. `mvn -B clean package -DskipTests` then `docker build -t forma .`
3. Start locally with a `.env` (never commit it): `DATABASE_URL`, `JWT_SECRET`, at least one of `GEMINI_API` / `GROQ_API` / `OPENROUTER_API`.
4. Confirm table exists: `\d ai_usage_event` (or run `db/migrations/001_ai_usage_event.sql`).
5. `POST /api/coach/chat` as a FREE user: reply 200, `remaining` drops by 1; `GET /api/coach/usage` matches.
6. Check `select provider, model, success, failure_kind, latency_ms from ai_usage_event order by created_at desc limit 10;` — a row per attempt, model names accepted by each vendor (no `BAD_REQUEST`).
7. Fallback test: set a wrong `GROQ_API`, chat again — expect an `AUTH` row for groq and a success from the next provider.
8. Remove all provider keys — expect 503 "not available" and no quota charged.
9. Vercel preview deployment first; add the three keys to Preview only; test `/api/coach/chat`; then merge.

# Milestone 2A additions (run by you; nothing here was run by Claude)
1. `mvn -B clean test` first. If compile/test errors appear in `entity/coach`, `repository/coach`, `CoachConversation*`, `StructuredOutputParser*`, send them back: 2A was never compiled with the real libraries.
2. On startup confirm tables `coach_conversation` and `coach_message` exist (or run `db/migrations/002_coach_conversations.sql`).
3. Legacy check: `POST /api/coach/chat` with only `{"message":"hi"}` still returns reply/plan/remaining/dailyLimit.
4. `POST /api/coach/conversations` -> id; `POST /api/coach/conversations/{id}/messages {"message":"...","clientMessageId":"<uuid>"}` twice with the same id: second call returns the same answer, `remaining` unchanged, one pair of rows in `coach_message`.
5. Ownership: call `GET /api/coach/conversations/{id}/messages` with a second user's token -> 404.
6. Plans: `{"message":"plan 3 days","responseType":"WORKOUT_PLAN"}` -> `type` WORKOUT_PLAN and `data.days[].exercises[]`; same for `NUTRITION_PLAN`. Check `ai_usage_event` rows with features `COACH_WORKOUT_PLAN` / `COACH_NUTRITION_PLAN`; invalid model JSON should show a repair attempt in the log ("Invalid ... answer").
7. Summary: send ~15 long messages in one conversation; then `GET /conversations/{id}` shows `hasSummary: true` and `ai_usage_event` has `COACH_SUMMARY`.
8. `responseType: FOOD_ANALYSIS` through `/chat` -> 400 ("needs a photo").

# Milestone 2B additions (run by you; Claude did NOT run Maven, Docker, a database or any provider)
1. `mvn -B clean test` FIRST. 2A and 2B were never compiled with the real Spring/Hibernate libraries. Send me any compile error
   (likely spots: `CoachController` multipart params, `ImageUsageRepository` native query, `GlobalExceptionHandler`).
   Expected new test classes: `FoodAnalysisParserTest` (8), `ImageQuotaServiceTest` (4), `FoodAnalysisServiceTest` (12), plus Part 1's `ImageValidatorTest`, `VisionRequestTest`, `VisionAdaptersTest`.
2. Table `image_usage` exists after startup (or run `db/migrations/003_image_usage.sql`). Confirm the unique constraint: `\d image_usage`.
3. Set a vision model (see `docs/AI_PROVIDERS.md`) and a key. Make a PREMIUM user (set `subscription_plan` and a future expiry in the DB).
4. `curl -H "Authorization: Bearer $JWT" -F image=@meal.jpg -F note="lunch" $URL/api/coach/food-analysis` -> 200, `type` FOOD_ANALYSIS, `remaining` 4, `isEstimate` true, `totals` equal the sum of `items`.
5. Same call as a FREE user -> 403, `image_usage` has no row. A text file renamed `x.jpg` -> 400, no row. `meal.png` sent with `Content-Type: image/jpeg` -> 400.
6. A file over 3 MB -> 413 (not 500). A request without the `image` part -> 400.
7. Use up the 5 analyses -> the 6th is 429 and `remaining` stays 0. `GET /api/coach/food-analysis/usage` matches. `GET /api/coach/usage` (chat) is unaffected.
8. Concurrency on real Postgres: fire 10 parallel requests as a user with 5 left (`seq 10 | xargs -P10 ...`); exactly 5 may succeed, `select usage_count from image_usage` never exceeds 5.
   (The unit test for this uses an in-memory fake, NOT PostgreSQL.)
9. Refund: temporarily set a wrong key / bad `AI_VISION_MODELS` id -> 502/503 and `usage_count` is back to what it was.
10. `select feature, capability, provider, model, success, failure_kind from ai_usage_event order by created_at desc limit 10;` -> `FOOD_IMAGE_ANALYSIS`, VISION. Confirm the logs contain no base64 / image data (only "N bytes, image/jpeg").
11. Chat regression: `POST /api/coach/chat` (plain, plan types, conversations) still behaves as in 2A.
12. Not built in 2B: the shared Premium-priority scheduler (see `MILESTONE_2B_TO_2C_HANDOFF.md`).
