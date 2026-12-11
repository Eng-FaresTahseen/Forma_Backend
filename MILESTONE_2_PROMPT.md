# MILESTONE 2 PROMPT — AI Coach features, Admin and Support

You are continuing a Spring Boot backend ("Forma", fitness/nutrition app, Flutter client built elsewhere).
You receive: the Milestone 1 source ZIP, `MILESTONE_1_REPORT.md` and this file. You do NOT have the previous
conversation. Read `MILESTONE_1_REPORT.md`, `docs/AI_PROVIDERS.md`, `docs/DEPLOYMENT.md` first.

## 0. First steps and warnings
1. **Use the latest local verification results, not the stale initial status in the original Milestone 1 report.**
   The user subsequently ran the real Maven/JUnit test suite locally: `mvn -B test` completed with 72 tests,
   0 failures and 0 errors; `mvn -B clean package` also completed with `BUILD SUCCESS` and produced
   `target/forma-0.0.1-SNAPSHOT.jar`. These results are recorded in the conversation's terminal logs.
   A Docker build was attempted but failed while Maven was downloading dependencies from Maven Central:
   `Remote host terminated the handshake`. This is currently an external dependency-transfer/build-environment
   failure, not evidence of a Java compilation failure. Do not claim Docker build or Vercel deployment succeeded.
   Re-run the Maven tests/package in the supplied source workspace. For Docker, retry the build and/or use
   BuildKit Maven dependency caching; report the real result. The test logs also show that the Spring context test
   connected to the configured Supabase development database and Hibernate applied schema updates. Keep test
   database use explicit and documented; do not accidentally point tests at a production database.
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

## 5. Android application release hosting and update management

The user has decided to use **GitHub Releases** as the initial public hosting location for Android APK files.
Cloudflare R2 was considered but was not activated because its billing setup required a payment method that the
user does not currently have. **Do not implement Cloudflare R2, S3 storage, or add storage credentials/dependencies.**
GitHub Releases is the selected initial file-hosting solution.

### 5.1 GitHub repository and asset conventions
- A separate **PUBLIC** GitHub repository is used only for distributing Forma app releases (not backend or Flutter source).
- Environment variables are exactly:
  - `GITHUB_RELEASE_OWNER`
  - `GITHUB_RELEASE_REPO`
  - `GITHUB_RELEASE_ASSET_NAME`
- The expected Android release asset filename is `forma-android.apk`.
- The repository is public. Do not require a GitHub Personal Access Token for reading public releases.
- Do not add a webhook in this milestone. Release synchronization is intentionally manual through a protected admin endpoint.
- APK files must be attached as **Release assets**; do not commit APK binaries into the repository's Git history.
- Each published version remains a separate GitHub Release, preserving the ability to inspect earlier releases and roll back the active release metadata if needed.

Add these names (with placeholder values only) to `.env.example` and document them for local configuration and Vercel Project Settings. Never commit a real `.env` or credentials.

### 5.2 Database model
Implement release metadata in PostgreSQL; do not store APK binary data in PostgreSQL or in the Vercel container.
Use an entity/repository/service structure consistent with the existing project. Support at least Android initially and keep `platform` extensible for future platforms.
Store, as appropriate:
- platform;
- version name/tag;
- monotonically increasing Android `versionCode`;
- `minimumSupportedVersionCode`;
- optional emergency `forceUpdate` flag;
- release notes (prefer GitHub release body);
- GitHub release ID/tag and publication timestamp;
- exact APK asset filename;
- `browser_download_url` obtained from GitHub's public Releases API;
- file size;
- SHA-256 checksum/digest when available or supplied during sync;
- active/current status and sync timestamp.
Enforce that there is at most one active release per platform. Preserve historical release records where practical.
Do not trust an arbitrary URL supplied by a client. The download URL must come from the configured public GitHub repository's verified release asset.

### 5.3 Required APIs
Implement these backend endpoints (adapt package conventions as appropriate, but keep these public API paths unless there is a strong documented reason to change them):

1. `GET /api/app-updates/check?platform=ANDROID&currentVersionCode=10` — **public, no JWT required**, because the app may check before login.
   Use query parameters `platform` and `currentVersionCode` (do not rely on a GET request body).
   Read the active release metadata from PostgreSQL; do not call GitHub for every app launch/check.
   Return a stable DTO containing at least:
   - `updateAvailable`;
   - `latestVersion` and `latestVersionCode`;
   - `minimumSupportedVersionCode`;
   - `forceUpdate` (true when the installed version is below the minimum supported version, or when the admin explicitly enables an emergency mandatory update for an available newer release);
   - `releaseNotes`;
   - `downloadUrl` pointing to the Spring download endpoint, not directly exposing a provider-specific implementation;
   - `fileSize`;
   - `sha256` when available.
   If no active release exists, respond safely with `updateAvailable: false` rather than an internal error.

2. `GET /api/app-updates/download?platform=ANDROID` — **public, no JWT required**.
   Return HTTP `302 Found` (or a semantically equivalent temporary redirect) to the active release's GitHub `browser_download_url` for the requested platform.
   Spring must not proxy/stream the APK bytes. The client is redirected and downloads directly from GitHub.
   Validate that the stored destination is a GitHub release asset URL from the configured repository to prevent open-redirect abuse. Do not accept a user-supplied arbitrary redirect URL.
   Return a clear not-found response if there is no active APK release.

3. `POST /api/admin/app-updates/sync` — **ADMIN only**.
   This is the manual synchronization action performed after the administrator publishes a GitHub Release. It must:
   - fetch the latest published release from the configured public repository using GitHub's public Releases API;
   - ignore drafts and prereleases;
   - locate the exact asset named by `GITHUB_RELEASE_ASSET_NAME` (`forma-android.apk` by default);
   - fail safely and leave the currently active release unchanged if the release or asset is missing/invalid;
   - accept/validate the admin-controlled metadata needed by the app, including `platform`, `versionCode`, `minimumSupportedVersionCode`, and the emergency `forceUpdate` flag;
   - obtain `version`/tag, release notes, publication timestamp, asset size, and `browser_download_url` from GitHub's release/asset response;
   - obtain SHA-256 from GitHub's asset digest if the API provides it, otherwise accept a validated SHA-256 value in the admin sync request. Do not download the entire APK through Vercel solely to calculate the checksum;
   - validate that version codes are monotonic and metadata is consistent;
   - save the new release metadata transactionally, then mark it active only after all validations succeed.
   Since the repo is public, no PAT is required for this read/sync flow. Do not implement a webhook or GitHub PAT requirement now.

### 5.4 Update behavior and security
- The update-check endpoint must compare the installed version code with the active release's version code.
- `updateAvailable` is true when the installed version is older than the latest active version.
- A mandatory update is required when the installed version is below `minimumSupportedVersionCode`, or an admin-set emergency `forceUpdate` applies to that available update.
- The check and download endpoints must remain publicly accessible before authentication. The sync endpoint and all release-management operations must require `ADMIN` authorization.
- Do not rely on Flutter hiding admin controls as security. Enforce authorization in Spring Security.
- Use DTO validation, safe error responses, timeouts, and bounded external HTTP calls to GitHub.
- Cache/synchronize GitHub release metadata in PostgreSQL. Never call GitHub on every user's update check; this avoids unnecessary latency and GitHub API rate-limit pressure.
- The initial release target is Android APK distribution. Do not claim this APK flow supports iOS; leave iOS distribution for its appropriate App Store/TestFlight path.

### 5.5 Publishing and operating procedure
Document the workflow clearly:
1. Build and sign `forma-android.apk` using the same Android signing identity used for previous updates; Android updates must keep the same application ID and signing certificate, and increase `versionCode`.
2. Create a new published GitHub Release in the configured public `Forma-Releases` repository; attach the asset with the exact configured filename `forma-android.apk`. A saved draft is not visible as the latest published release.
3. Call the protected `POST /api/admin/app-updates/sync` endpoint with the platform/version policy metadata.
4. Verify the active release through `GET /api/app-updates/check` using an older `currentVersionCode`.
5. Verify the download endpoint returns a 302 redirect to the expected GitHub asset.
Do not automatically activate a release before its asset and metadata have been validated.

### 5.6 Tests
Add automated tests for:
- no active release;
- no update available;
- optional update available;
- mandatory update due to minimum supported version;
- emergency force update;
- successful GitHub release/asset synchronization;
- draft/prerelease rejection;
- missing/wrongly named APK asset;
- non-monotonic version code rejection;
- failed GitHub API call leaving the previous active release unchanged;
- correct 302 redirect;
- rejection of non-GitHub/untrusted redirect URLs;
- unauthenticated sync denied and ADMIN sync allowed;
- public check/download endpoints accessible before login.
Use mocked GitHub HTTP responses in automated tests; do not require a real GitHub call during the test suite.

## 6. Quality gates and final deliverables
- Run `mvn -B test` and `mvn -B clean package`; report real results. If the build environment cannot reach Maven Central, say so plainly — never claim unverified results.
- Verify no secrets in sources/ZIP; keep `.env.example` current.
Deliver: complete backend source ZIP (both milestones, excluding `.env`, `target/`, `node_modules`, credentials), final implementation report, API documentation,
env-variable documentation (including the three GitHub release variables), database migration documentation, deployment instructions (incl. what to add in Vercel settings),
GitHub Release publishing/synchronization instructions, test results, and known limitations.
