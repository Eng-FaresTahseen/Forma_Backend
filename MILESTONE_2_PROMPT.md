# MILESTONE 2 PROMPT — AI Coach features, Admin and Support

You are continuing a Spring Boot backend ("Forma", fitness/nutrition app, Flutter client built elsewhere).
You receive: the Milestone 1 source ZIP, `MILESTONE_1_REPORT.md` and this file. You do NOT have the previous
conversation. Read `MILESTONE_1_REPORT.md`, `docs/AI_PROVIDERS.md`, `docs/DEPLOYMENT.md` first.

## 0. First steps and warnings
1. **Milestone 1 was never built.** Run `mvn -B test` first and fix any compile/test problems in the
   Spring/Jackson/Mockito parts (`ai/provider/*`, `ai/config/*`, `CoachService`, `ProviderAdaptersTest`,
   `CoachServiceTest`) before adding features. Only the pure-Java core (`com.ft.forma.ai.*`) was compiled and tested (35 tests).
2. Do not recreate or rewrite finished Milestone 1 work; extend it.
3. No payment processing. No Flutter UI.

## 1. Deployment rules (apply to everything you do)
- Forma's backend repo is connected to GitHub + Vercel with automatic deployments. Treat it as live.
- `vercel.json` is `{"framework":"container"}`; `Dockerfile` builds with `maven:3.10-eclipse-temurin-27` and runs
  `java -jar app.jar` on PORT 80. The backend runs as a container on Vercel. Preserve this unless technically necessary.
- Never push/merge to the production branch, never change production env vars, never commit `.env`, never put secrets
  in ZIPs, keep `.env.example` updated (names + placeholders only). User reviews before pushing.
- Env var names are fixed: `GROQ_API`, `OPENROUTER_API`, `GEMINI_API` (older `GEMINI_API_KEYS`/`GEMINI_API_KEY` still read as fallback).
  Document which must be added manually in Vercel Project Settings.
- Vercel container limits (duration, memory, concurrency) were never checked: check them. Do NOT build an in-memory global queue
  that pretends to work across instances. Shared scheduling must use shared infra (PostgreSQL first, e.g.
  `SELECT ... FOR UPDATE SKIP LOCKED` with priority ordering; document alternatives such as Redis/Upstash/QStash and costs
  if PostgreSQL is not enough). Premium gets higher priority; Free must still be eligible (use aging so Free never starves).

## 2. Project description and original architecture
Base package `com.ft.forma`, Spring Boot 4.0.0, Java 21, PostgreSQL, Hibernate `ddl-auto=update` (no migration tool;
document SQL under `db/migrations/`), JWT auth (`JwtService`, `JwtAuthenticationFilter`, refresh tokens, stateless; principal =
user UUID string, **no roles/authorities yet**), `RateLimitFilter` (in-memory, per instance), `IdempotencyService`.
Jackson 2 is held in `config/JsonSupport` (Boot 4 web layer uses Jackson 3).
Layers: `controller` (`/api/auth`, `/api/profile`, `/api/workout`, `/api/nutrition`, `/api/progress`, `/api/groups`, `/api/coach`, `/`),
`service`, `repository/<area>`, `entity/<area>` (identity: User, Profile, RefreshToken, UserPlan; workout: Plan/Day/Exercise/Set/Log;
nutrition: Goal/Log; progress: WeightLog; social: CrewGroup/GroupMember/PointEvent; common: IdempotencyRecord, CoachUsage, AiUsageEvent),
`logic` (calculators, PlanGenerator), `dto`, `security`, `exception/GlobalExceptionHandler`.
Public routes: POST `/api/auth/{signup,login,logout,refresh}` and GET `/`; everything else needs a JWT.
Existing coach endpoints: `POST /api/coach/chat` (`ChatRequest{message, history[<=20 of {role user|coach, text}]}` ->
`ChatResponse{reply, plan, remaining, dailyLimit}`), `GET /api/coach/usage`. Keep these contracts working.
Plans: `User.subscriptionPlan` ("PREMIUM"/empty) + `subscriptionExpiresAt`; `getEffectivePlan()` -> `UserPlan.FREE|PREMIUM`.
Quota: `CoachQuotaService` (reserve with `coach_usage` upsert, refund on failure), limits in `CoachPlans` (`coach.free/premium.*`).

## 3. Milestone 1 deliverables you can rely on
- `ai/AiProvider` (Strategy) with adapters `GeminiProvider`, `GroqProvider`, `OpenRouterProvider` (OpenAI-compatible base) over `HttpTransport`.
- `ai/AiRouter`: `generate(CallContext{userId, plan, feature}, AiRequest)`; ordered fallback, retry, cooldowns, time budget, usage recording;
  throws `AiUnavailableException(reason BUSY|MISCONFIGURED|NOT_CONFIGURED|FAILED)` or `AiProviderException(BLOCKED)`.
- `AiRequest{systemPrompt, messages, maxOutputTokens, thinkingLevel, capability TEXT|VISION}` — **no image field yet**; add one.
- `RoutingTable` (`AI_ROUTE_{FREE|PREMIUM}_{TEXT|VISION}`), `CapabilityDetector`, `ProviderHealthTracker` (in memory, per instance),
  `Conversation.normalize`, `AiUsageRecorder` -> table `ai_usage_event` (+ `AiUsageEventRepository.summarySince`).
- `CoachService` already goes through the router (feature "COACH_CHAT"). Defaults and env vars: `application.properties`, `.env.example`.
- Limitations: see `MILESTONE_1_REPORT.md` section 5.

## 4. What to implement (all of it; leave nothing undocumented/unfinished)
1. Improved conversation context management (server-side conversation storage; keep the stateless `history` path working for the existing app).
2. Conversation summarization (compress old turns; use the router, count it in usage with its own feature name).
3. User-specific context retrieval (extend `CoachContextBuilder`: profile, goals, plan, workouts, nutrition logs, weight trend).
4. Structured AI response contracts: response types TEXT, WORKOUT_PLAN, NUTRITION_PLAN, FOOD_ANALYSIS with validated JSON schemas,
   repair/retry on invalid JSON, never leaking provider details. Keep plain `ChatResponse` compatible for TEXT.
5-8. Implement the four response types (TEXT, WORKOUT_PLAN, NUTRITION_PLAN, FOOD_ANALYSIS).
9. Vision-capable model routing (use `AiCapability.VISION`, extend adapters to send images: Gemini `inlineData`, OpenAI-style `image_url`).
10. Food image analysis endpoint (size/type limits, no image persistence unless justified, Vercel request-size limits checked).
11. Premium image-analysis quotas (daily, config-driven; reserve/refund like text quota).
12. Premium request prioritization and 13. a Vercel-compatible shared scheduling mechanism (see section 1; PostgreSQL-backed, tested for
    concurrency, Premium first, Free not starved, timeouts, cleanup of stale jobs).
14. Secure ADMIN and USER roles (role column + migration, JWT claim or DB lookup, `hasRole` rules, no self-promotion, bootstrap admin via env var
    documented; add `GrantedAuthority` in `JwtAuthenticationFilter`; keep 401/403 JSON shape).
15. Admin dashboard APIs; 16. usage analytics (from `ai_usage_event`: per provider/model/plan/day, failures, latency, tokens; users, quotas).
17. Manual Premium subscription requests (user creates request; no payment); 18. admin approve/reject (sets `subscriptionPlan`/expiry, audit trail).
19. In-app support tickets; 20. client-admin messaging in tickets; 21. ticket statuses (e.g. OPEN, IN_PROGRESS, WAITING_USER, RESOLVED, CLOSED) with valid transitions.
22. Security and authorization tests (role boundaries, IDOR on tickets/requests/conversations, unauthenticated access).
23. Integration and regression tests (existing coach/quota/auth behaviour must still pass).
Follow the original product requirements of the user where they add detail beyond this list; ask only if something is genuinely contradictory.

## 5. Quality gates and final deliverables
- Run `mvn -B test` and `mvn -B clean package`; report real results. If the build environment cannot reach Maven Central, say so plainly — never claim unverified results.
- Verify no secrets in sources/ZIP; keep `.env.example` current.
Deliver: complete backend source ZIP (both milestones, excluding `.env`, `target/`, `node_modules`, credentials), final implementation report, API documentation,
env-variable documentation, database migration documentation, deployment instructions (incl. what to add in Vercel settings), test results, known limitations.
