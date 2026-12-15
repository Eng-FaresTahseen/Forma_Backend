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
- 2C-3 adds no environment variables.
- Roles (2C-2): `FORMA_BOOTSTRAP_ADMIN_USER_ID` (optional; UUID of an existing account; first-admin bootstrap, see `docs/ROLES_AND_ADMIN.md`)
- App updates (2C-5): `GITHUB_RELEASE_OWNER`, `GITHUB_RELEASE_REPO`, `GITHUB_RELEASE_ASSET_NAME` (public repo, no token; read via `github.release.*` properties; placeholders in `.env.example`)
- Startup tuning (Vercel startup audit, all optional, defaults keep old behaviour): `JAVA_OPTS`, `JPA_DDL_AUTO`, `JPA_BOOTSTRAP_MODE`. DB credentials may be given as `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` instead of inside `DATABASE_URL`.

## Phase status
| Phase | Status | Source/report/handoff | Notes |
|---|---|---|---|
| Milestone 1 | **COMPLETE** (build/tests user-reported) | `MILESTONE_1_REPORT.md`, `FORMA_MILESTONE_1_TO_2A_HANDOFF.md` | User reported 72 tests passed, Maven package OK, Docker image built. Static count: 72 `@Test`. |
| 2A | **IMPLEMENTED (static only, NOT runtime-verified)** | `MILESTONE_2A_REPORT.md`, `MILESTONE_2A_TO_2B_HANDOFF.md`, `docs/COACH_API.md` | Conversations, summaries, topic context, WORKOUT_PLAN/NUTRITION_PLAN. User must run `mvn test` and the checklist. |
| 2B | **IMPLEMENTED (not Maven-verified); scheduler gap closed by 2C-1** | `MILESTONE_2B_REPORT.md`, `MILESTONE_2B_TO_2C_HANDOFF.md` | Vision layer, `POST /api/coach/food-analysis`, `FoodAnalysisData`, image quota, docs done. The shared Premium-priority scheduler was missing after 2B; it is now delivered by 2C-1 (below). |
| 2C-1 | **IMPLEMENTED (static review only; NOT compiled, NOT run)** | `MILESTONE_2C1_REPORT.md`, `MILESTONE_2C1_TO_2C2_HANDOFF.md`, `docs/AI_SCHEDULER.md` | Shared PostgreSQL-backed AI scheduler (Premium priority + Free aging). |
| 2C-2 | **IMPLEMENTED (static review only; NOT compiled, NOT run)** | `MILESTONE_2C2_REPORT.md`, `MILESTONE_2C2_TO_2C3_HANDOFF.md`, `docs/ROLES_AND_ADMIN.md` | USER/ADMIN roles (DB-loaded per request), first-admin bootstrap by user id, `/api/admin/**` = ADMIN only, `GET /api/admin/me`. |
| 2C-3 | **IMPLEMENTED (static review only; NOT compiled, NOT run)** | `MILESTONE_2C3_REPORT.md`, `MILESTONE_2C3_TO_2C4_HANDOFF.md`, `docs/ADMIN_API.md` | Admin dashboard/AI analytics/registrations/paginated users + manual Forma Pro request/approve/reject/activate/extend/deactivate with audit. Migration 006. |
| 2C-4A | **IMPLEMENTED (static review only; NOT compiled, NOT run)** | `MILESTONE_2C4A_REPORT.md`, `MILESTONE_2C4A_TO_2C4B_HANDOFF.md`, `docs/SUPPORT_API.md` | Support tickets, public messages, internal admin notes, read tracking, summary counts. Migration 007. |
| 2C-4B | **IMPLEMENTED (static review only; NOT compiled, NOT run)** | `MILESTONE_2C4B_REPORT.md`, `MILESTONE_2C4B_TO_2C5_HANDOFF.md`, `docs/FAQ_AND_REDEMPTION_API.md` | FAQ (user read of active entries, ADMIN management) and one-time Forma Pro redemption codes (ADMIN create/list/revoke, user redeem). Migration 008. Build, tests, SQL execution and runtime: NOT RUN - explicitly skipped at the user's request. |
| 2C-5 | **IMPLEMENTED (static review only; NOT compiled, NOT run)** | `MILESTONE_2C5_REPORT.md`, `MILESTONE_2C5_HANDOFF.md`, `docs/APP_UPDATES_API.md` | GitHub Releases Android update API: ADMIN sync, user update check, download redirect. Migration 009. Build, tests, SQL execution, GitHub API calls and runtime: NOT RUN - explicitly skipped at the user's request. Final implementation milestone of the current backend roadmap; consolidated Flutter guide + OpenAPI still to do. |
| 3C-1 | **IMPLEMENTED; migration SQL-verified locally; Maven NOT run** | `FORMA_AI_3C1_REPORT.md`, `FORMA_AI_3C1_TO_3C2_HANDOFF.md`, `docs/PLAN_CATALOGUE_AND_PRO_MIGRATION_3C1.md` | Plan catalogue (FREE/PRO/MAX), PREMIUM->PRO rename. Migration 013. |
| 3C-2A | **IMPLEMENTED; Maven NOT run, migration 014 NOT run** | `FORMA_AI_3C2A_REPORT.md`, `FORMA_AI_3C2A_TO_3C2B_HANDOFF.md`, `docs/PLAN_AI_ENTITLEMENTS_3C2A.md` | Configurable FREE/PRO AI entitlements, no enforcement. Migration 014. |
| 3C-2B | **IMPLEMENTED; Maven NOT run, migration 015 / SQL check NOT run** | `FORMA_AI_3C2B_REPORT.md`, `FORMA_AI_3C2B_TO_3C2C_HANDOFF.md`, `docs/AI_USAGE_LEDGER_3C2B.md` | Persistent monthly per-user usage ledger derived from `ai_usage_event`. Migration 015. |
| 3C-2C | **IMPLEMENTED; Maven NOT run, migration 016 / SQL check / race test NOT run** | `FORMA_AI_3C2C_REPORT.md`, `FORMA_AI_3C2C_TO_3C2D_HANDOFF.md`, `docs/AI_QUOTA_RESERVATION_3C2C.md` | Monthly token+cost quota reservation (not wired into AI features). Migration 016. |
| 3C-3A | **IMPLEMENTED (written, NOT compiled, NOT run)** | `FORMA_AI_3C3A_REPORT.md`, `FORMA_AI_3C3A_TO_3C3B_HANDOFF.md`, `docs/SUBSCRIPTION_TERMS_3C3A.md` | `subscription_term` data model (MONTHLY/ANNUAL/CUSTOM, price snapshot), migration 018 + legacy backfill. No workflow writes it yet. |
| 3C-3B | **IMPLEMENTED (written, NOT compiled, NOT run)** | `FORMA_AI_3C3B_REPORT.md`, `FORMA_AI_3C3B_TO_3C3C_HANDOFF.md`, `docs/SUBSCRIPTION_LIFECYCLE_3C3B.md` | Central `SubscriptionLifecycleService`; admin approval/change and redemption write terms + user row + audit atomically. Migration 019. |
| 3C-2E | **IMPLEMENTED (written, NOT compiled, NOT run)** | `FORMA_AI_3C2E_REPORT.md`, `FORMA_AI_3C2E_HANDOFF.md`, `docs/AI_QUOTA_INTEGRATION_3C2E.md` | Quota gateway on every AI call, central error codes, monthly usage block. Completes 3C-2. No migration. |
| 3C-2D | **IMPLEMENTED; Maven/JUnit, migration 017 / SQL check NOT run** | `FORMA_AI_3C2D_REPORT.md`, `FORMA_AI_3C2D_TO_3C2E_HANDOFF.md`, `docs/AI_QUOTA_SETTLEMENT_3C2D.md` | Settlement/reconciliation of reservations (success, failed-billable, release), overage recording, idempotent + status-gated. Migration 017. |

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
- `User.subscription_plan` (string) + `getEffectivePlan()` map to `UserPlan{FREE,PRO}` (renamed from PREMIUM in 3C-1; legacy `PREMIUM` rows are still read as PRO).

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


## Milestone 2C-1 - shared AI scheduler (implemented; static review only)
Verification legend: **implemented** = code written; **statically reviewed** = read by Claude, brace/import sanity script only; **user-reported tested** = nothing for 2C-1;
**not verified** = everything that needs Maven, PostgreSQL, Docker, Vercel or a provider (`NOT RUN - explicitly skipped at the user's request`).

- Single boundary: new interface `ai/AiGateway` (`generate(CallContext, AiRequest)`, `hasConfiguredProvider(plan, capability)`). `AiRouter implements AiGateway` (logic unchanged).
  `CoachService`, `CoachConversationService`, `FoodAnalysisService` now inject `AiGateway`; the `@Primary` bean `ScheduledAiGateway` (`ai/scheduler/`) wraps `AiRouter`. Call sites: `CoachService.ask`, `CoachConversationService.callRouter` (chat/plans/repairs) and `maybeSummarize`, `FoodAnalysisService.callRouter` (analysis + repair). No other `ai.generate` caller exists.
- Ticket model (`ai_job`, entity `entity/common/AiJob`, repo `repository/common/AiJobRepository`, store `ai/scheduler/PostgresTicketStore` behind the seam `TicketStore`): the DB holds coordination tickets only; the owning instance executes its own prompt; stale grants/leases expire and are never re-queued. Admission + dispatch serialised by `pg_advisory_xact_lock`; ranking in `AiJobQueuePolicy` (`score = secondsWaited + boost`, PREMIUM boost 15 s).
- Errors: `AiUnavailableException.Reason` gained `OVERLOADED` (-> 503, BUSY message) and `TOO_MANY_REQUESTS` (-> 429). Mapped in the three services. Quota logic untouched (refund once by existing catch blocks).
- Migration `db/migrations/004_ai_job_scheduler.sql` (idempotent). **Migrations 001-003 were NOT in the ZIP supplied for 2C-1** (also no `docs/COACH_API.md`, reports, `mvnw`); the ledger above refers to them; keep your own copies.
- Config (all optional, env names): `AI_SCHEDULER_ENABLED`, `AI_SCHEDULER_MAX_CONCURRENT` (4), `AI_SCHEDULER_MAX_QUEUE_DEPTH` (40), `AI_SCHEDULER_MAX_FREE_QUEUE_DEPTH` (30), `AI_SCHEDULER_MAX_ACTIVE_PER_USER` (3), `AI_SCHEDULER_MAX_WAIT_SECONDS` (20), `AI_SCHEDULER_SUMMARY_MAX_WAIT_SECONDS` (5), `AI_SCHEDULER_POLL_INTERVAL_MILLIS` (400), `AI_SCHEDULER_GRANT_LEASE_SECONDS` (10), `AI_SCHEDULER_EXECUTION_LEASE_SECONDS` (75), `AI_SCHEDULER_PREMIUM_HEAD_START_SECONDS` (15), `AI_SCHEDULER_RETENTION_HOURS` (24). Defaults are starting values, not verified platform limits.
- New tests (written, never run): `ai/scheduler/AiJobQueuePolicyTest` (6), `ai/scheduler/ScheduledAiGatewayTest` (18, with test fake `FakeTicketStore`), `service/SchedulerFailureMappingTest` (3). Static `@Test` count in the whole project is now 149 (was 122 per source count). Existing test files untouched.
- Docs: `docs/AI_SCHEDULER.md`; checklist section "Milestone 2C-1 additions".
- Still per-instance (unchanged): `ProviderHealthTracker`, `RateLimitFilter`, `GeminiKeyPool`.
- Remaining phases: 2C-2, 2C-3, 2C-4, 2C-5 (table above). Do not start them from this ledger entry.


## Milestone 2C-2 - USER/ADMIN roles and authorization foundation (implemented; static review only)
Verification legend as in 2C-1: **implemented** = code written; **statically reviewed** = read by Claude + brace/unused-import script; **user-reported tested** = nothing for 2C-2;
**not verified** = everything needing Maven, PostgreSQL, Spring startup, Docker or Vercel (`NOT RUN - explicitly skipped at the user's request`).

- Audit of the actual source (before the change): `users` had no role; `JwtAuthenticationFilter` gave every valid token EMPTY authorities; `SecurityConfig` = `permitAll` for `POST /api/auth/{signup,login,logout,refresh}` and `GET /`, everything else `authenticated()`; no `/api/admin` route existed; Spring Boot's default generated-password in-memory user was auto-configured (unreachable because formLogin/httpBasic are disabled, but logged); a token of a deleted account still authenticated. JWT = subject + iat + exp only. Refresh tokens: SHA-256 hashed in `refresh_tokens`, rotation + reuse detection (untouched).
- Roles: `entity/identity/UserRole {USER, ADMIN}` (+ `authority()`, `fromStored()`), `User.role` (`users.role`, STRING, NOT NULL default `USER`, **no setter**, `getRole()`). Plan (`FREE`/`PREMIUM`) untouched and independent.
- Role loading: **database per authenticated request** (`security/UserRoleResolver` <- `DbUserRoleResolver` -> `UserRepository.findRoleNameById`). JWT format unchanged; old tokens keep working as the account's current role; demotion is immediate; deleted account -> 401; DB read failure in the filter -> 503 JSON.
- `JwtAuthenticationFilter(JwtService, UserRoleResolver)` sets `ROLE_USER` / `ROLE_ADMIN`; principal is still the user-id `String`.
- `SecurityConfig`: `/api/admin/**` -> `hasRole("ADMIN")` (first rule); 401/403 JSON shapes unchanged; new `UserDetailsService noInMemoryUsers` bean removes the default generated-password user. `GlobalExceptionHandler`: `AccessDeniedException` -> 403 standard shape.
- Signup: always `USER`; `SignupRequest` has `@JsonIgnoreProperties(ignoreUnknown = true)` so client `role`/plan fields are ignored. All `@RequestBody` types audited: none binds role/plan (guard test `RequestDtosHaveNoPrivilegeFieldsTest`).
- First admin: `security/AdminBootstrap` (ApplicationRunner) + env `FORMA_BOOTSTRAP_ADMIN_USER_ID` (UUID of an existing account). Promotes at startup only while NO admin exists (atomic `UserRepository.promoteToAdminIfNoAdmin`), never creates accounts, never logs the id, never blocks startup. SQL alternative documented.
- Endpoint: `GET /api/admin/me` -> `AdminDtos.AdminMeResponse{id, publicId, name, email, role, plan}` via `AdminService` + `AdminController`. No dashboard/user management.
- Migration `db/migrations/005_user_roles.sql` (idempotent; backfills USER, default + NOT NULL, `ck_users_role`, partial index `idx_users_admin`). Next free number: **006**.
- New tests (written, never run): `security/JwtAuthenticationFilterTest` (7), `security/AdminBootstrapTest` (7), `service/AuthServiceRoleTest` (3), `security/RequestDtosHaveNoPrivilegeFieldsTest` (1). Static `@Test` count was 149 -> now 167. Not covered by any test: the real `SecurityFilterChain` 401/403/200 behaviour and the native SQL (manual checklist items 6, 8-12).
- Docs: `docs/ROLES_AND_ADMIN.md`; checklist section "Milestone 2C-2 additions".
- Observations (not changed): `AuthService.ACCESS_DURATION` (1 h) is what the API reports as `expiresIn`, while the token really lives `JWT_EXPIRATION_MS` (default 3 600 000 ms); `Dockerfile` Java 27 vs pom Java 21; `RateLimitFilter`, `ProviderHealthTracker`, `GeminiKeyPool` still per instance; `subscription_plan`/`subscription_expires_at` have no write path in code (set in SQL) - 2C-3 adds it; `docs/COACH_API.md`, migrations 001-003 and older reports are still absent from the ZIP.
- Remaining phases: 2C-3 (admin dashboard/analytics/user management + manual Pro subscriptions), 2C-4 (support tickets), 2C-5 (GitHub Releases update metadata). Do not start them from this entry.

## Milestone 2C-3 state (implemented; static review only; NOT compiled, NOT run)
Verification legend: **implemented** = code written; **statically reviewed** = read through by Claude only; **user-reported tested** = nothing in 2C-3 (only Milestone 1 has user-reported results); **not verified** = everything runtime (compile, tests, SQL, security chain, locks).
- Migration **006_admin_subscriptions.sql** (next free number **007**): `subscription_request`, `subscription_audit`, partial unique index `uk_subreq_one_pending`, CHECKs, FK, `idx_users_created_at`. Hibernate creates the tables too; only the script adds the index/constraints.
- Entities `entity/subscription/{SubscriptionRequest, SubscriptionRequestStatus, SubscriptionAudit}`; repositories `repository/subscription/*`, `repository/admin/AdminQueryRepository` (NamedParameterJdbcTemplate, read-only aggregates, whitelisted SQL fragments).
- `User`: new `getSubscriptionExpiresAt()`, `hasStoredPremium()`, `grantPremium(Instant)`, `revokePremium()` (the only plan write path; still no role setter). `UserRepository.lockById(UUID)` = native `SELECT id ... FOR UPDATE`.
- Services `AdminAnalyticsService` (dashboard, AI analytics, registrations, user list/detail/usage), `SubscriptionService` (user requests + admin decisions + direct changes + audit).
- Controllers `AdminDashboardController`, `AdminUserController`, `AdminSubscriptionRequestController` (all under `/api/admin/**`), `SubscriptionRequestController` (`/api/subscription-requests`). DTOs `SubscriptionDtos`, `AdminAnalyticsDtos`.
- Contracts: `docs/ADMIN_API.md`. Tests added (not executed): `SubscriptionServiceTest`, `AdminAnalyticsServiceTest`, `AdminQueryRepositoryTest`; `RequestDtosHaveNoPrivilegeFieldsTest` extended.
- Product rules: effective plan unchanged (`getEffectivePlan()`); expired Premium = FREE automatically; new grants always carry an expiry; an admin cannot decide their own request; direct admin changes and approvals are audited.
- Known data limits: no account-status field; no persisted Forma rate-limit/quota-rejection events; `ai_usage_event` counts provider attempts, not operations.
- No existing route or payload was changed.

## Milestone 2C-4A state (implemented; static review only; NOT compiled, NOT run)
Verification legend as before: **implemented** = code written; **statically reviewed** = read through by Claude + brace/unused-import script; **user-reported tested** = nothing in 2C-4A; **not verified** = everything runtime. **Build, tests, SQL execution and runtime: NOT RUN - explicitly skipped at the user's request.**
- Migration **007_support_tickets.sql** (latest before it was 006; next free number **008**): `support_ticket`, `support_message`, `support_internal_note`, `support_event`, FKs, CHECKs, indexes (incl. partial `idx_support_ticket_user_active`). Only the script adds FKs/CHECKs/indexes; Hibernate would create bare tables.
- Entities `entity/support/{SupportTicket, SupportMessage, SupportInternalNote, SupportEvent, SupportCategory, SupportTicketStatus, SupportAuthorSide, SupportEventType, SupportTransitions}` (plain UUID columns, no relations). Repositories `repository/support/{SupportTicketRepository (findByIdForUpdate), SupportMessageRepository, SupportInternalNoteRepository, SupportEventRepository, SupportQueryRepository (JDBC: admin id page, user unread, admin summary)}`.
- Services: `SupportService` (user side; never sees notes: no note repository injected), `AdminSupportService` (DB-role re-check on every call; notes, assignment, status, summary), `SupportText` (cleaning). Controllers: `SupportController` (`/api/support`), `AdminSupportController` (`/api/admin/support`). DTOs `dto/SupportDtos`.
- Routes: user `POST|GET /api/support/tickets`, `GET /tickets/{id}`, `GET|POST /tickets/{id}/messages`, `POST /tickets/{id}/close|read`, `GET /api/support/unread-count`; admin `GET /api/admin/support/tickets` (filters), `GET /tickets/{id}`, `GET|POST /tickets/{id}/messages`, `PATCH /tickets/{id}/status`, `PUT /tickets/{id}/assignee`, `GET|POST /tickets/{id}/notes`, `POST /tickets/{id}/read`, `GET /api/admin/support/summary`. Contract: `docs/SUPPORT_API.md`.
- Rules: categories ACCOUNT/SUBSCRIPTION/WORKOUT/NUTRITION/AI_COACH/BUG_REPORT/OTHER; statuses OPEN/IN_PROGRESS/RESOLVED/CLOSED with `SupportTransitions` (CLOSED terminal; only ADMIN -> IN_PROGRESS/RESOLVED; admin may also close); no implicit status change; cap **5 active (not CLOSED) tickets per user** under the user-row lock (`users.lockById`); create is idempotent through the existing `Idempotency-Key` / `IdempotencyService`; limits subject 120, message 4000, note 2000; pages 50/100/100; admin cannot act on own ticket; rate limit rules added to `RateLimitFilter` (tickets 10/min, messages 30/min per user).
- Read tracking: timestamps on the ticket (`lastUserMessageAt`, `lastAdminMessageAt`, `userLastReadAt`, `adminLastReadAt`); explicit `POST .../read` on both sides; shared admin inbox marker; notes never affect unread; read markers do not move `lastActivityAt`.
- Tests added (never run): 63 `@Test` in `support/*` (3 classes), `repository/support/SupportQueryRepositoryTest`, `service/SupportServiceTest`, `service/AdminSupportServiceTest`; `RequestDtosHaveNoPrivilegeFieldsTest` extended. Static `@Test` count: 186 -> 249. Not covered by any test: real row locks, the SQL, the security chain, Idempotency JSON round trip (checklist items 2-8, 14-16).
- Docs: `docs/SUPPORT_API.md`, `docs/ADMIN_API.md` (one cross-reference line), `docs/FORMA_MILESTONE_2C4A_PROMPT.md` (copy of the prompt), checklist section "Milestone 2C-4A additions".
- Not implemented (by scope): FAQ, redemption codes (2C-4B); application updates (2C-5); attachments, push notifications, message edit/delete, email notification, assignment workload routing.
- No existing route or payload was changed. Existing environment variables: none added.

## Milestone 2C-4B state (implemented; static review only; NOT compiled, NOT run)
Verification legend as before: **implemented** = code written; **statically reviewed** = read through by Claude + brace/unused-import script; **user-reported tested** = nothing in 2C-4B; **not verified** = everything runtime. **Build, tests, SQL execution and runtime: NOT RUN - explicitly skipped at the user's request.**
- Migration **008_faq_and_redemption_codes.sql** (latest before it was 007; **next free number 009**): `faq_entry`, `pro_redemption_code` (UNIQUE `uk_redcode_hash`, CHECKs incl. state consistency, FKs ON DELETE SET NULL, indexes), and `ck_subaudit_action` recreated with `CODE_REDEEMED` (006 untouched; a Hibernate-made `subscription_audit_action_check` is dropped if present). Only the script adds constraints/FKs/indexes.
- FAQ: entities `entity/faq/{FaqEntry, FaqCategory}` (GENERAL/ACCOUNT/SUBSCRIPTION/WORKOUT/NUTRITION/AI_COACH/PRIVACY/OTHER), repo `repository/faq/FaqEntryRepository` (explicit finders, no null-parameter JPQL), `service/FaqService` (DB-role re-check on every admin call), `dto/FaqDtos`. Routes: user `GET /api/faq?category&page&size` (ACTIVE only; default size 100, max 200); admin `GET|POST /api/admin/faq`, `GET|PUT /api/admin/faq/{id}`, `PATCH /api/admin/faq/{id}/active`. Limits: question 300, answer 4000, displayOrder 0..100000; plain text; nothing seeded.
- Redemption codes: entity `entity/subscription/{RedemptionCode (no hash getter), RedemptionCodeStatus {ACTIVE, REDEEMED, REVOKED}}` (EXPIRED derived), repo `RedemptionCodeRepository` (`findByCodeHashForUpdate`, `findByIdForUpdate` = PESSIMISTIC_WRITE), `service/RedemptionCodes` (generate/normalise/hash), `service/RedemptionCodeService`, `dto/RedemptionCodeDtos`. Code = `FORMA-XXXX-XXXX-XXXX-XXXX` (16 Crockford base32 chars, 80 bits, `SecureRandom`); stored as SHA-256 hex of `"forma-pro-code-v1:"+canonical` (no pepper, no new env var); raw code only in the create response (`no-store`).
- Routes: admin `POST /api/admin/redemption-codes` (201, raw code once), `GET` (status filter ACTIVE|EXPIRED|REDEEMED|REVOKED), `GET /{id}`, `POST /{id}/revoke`; user `POST /api/redemption-codes/redeem` body `{"code":"..."}` only -> `{plan, expiresAt, grantedDays, extended}`.
- Redeem = one `@Transactional`: `users.lockById` -> code `FOR UPDATE` -> checks -> `SubscriptionService.grantFromCode` (propagation MANDATORY; audit `CODE_REDEEMED` with actor = redeeming user, then `User.grantPremium`) -> mark REDEEMED. From now if no active Pro; from the existing future expiry if active (never shortens). Active Pro without expiry, or result > ~5 years -> 409 and the code is NOT consumed. Unknown/malformed/used/revoked/expired -> one identical 400 message.
- `SubscriptionAudit.Action` gained `CODE_REDEEMED`; `SubscriptionService` gained `grantFromCode` + `CodeGrant` only (no existing method changed).
- `RateLimitFilter`: `RULES` is now `Map.ofEntries` (9 rules); redeem = 5/min per user plus a new `IP_RULES` map (20/min per IP) applied on top. Still per instance.
- Tests added (never run): `service/RedemptionCodesTest` (7), `service/RedemptionCodeServiceTest` (19), `service/FaqServiceTest` (10); `RequestDtosHaveNoPrivilegeFieldsTest` lists the 5 new request DTOs. Static `@Test` count: 249 -> 285. Not covered by any test: real row locks / concurrent redemption, rollback of audit+plan on failure, the SQL, the security chain, JSON binding, the rate-limit filter.
- Docs: `docs/FAQ_AND_REDEMPTION_API.md` (new), `docs/ADMIN_API.md` (cross-reference), `docs/FORMA_MILESTONE_2C4B_PROMPT_COMPACT.md` (prompt copy), checklist section "Milestone 2C-4B additions". No environment variables added; `.env.example` unchanged.
- Not implemented (by scope): 2C-5 application updates, payments, Flutter UI, the consolidated Flutter API guide, bulk code generation, code reporting/export, FAQ translations/search, per-user "my redemptions" history route.
- No existing route or payload was changed.

## Milestone 2C-5 state (implemented; static review only; NOT compiled, NOT run)
- Migration **009_app_releases.sql** (next free number **010**): table `app_release`, UNIQUE `uk_app_release_platform_version` (platform, version_code; also serves the "latest" query) and `uk_app_release_github_asset`, CHECKs (platform, version bounds, size, sha256 format/source, URL prefix), FK `synced_by` -> users ON DELETE SET NULL. Only the script adds constraints.
- Code: `appupdate/{AppUpdateConfig, GithubRelease, GithubReleaseClient, JdkGithubReleaseClient, GithubReleaseParser, GithubUnavailableException, DownloadUrlPolicy, UpdatePolicy, AppUpdateSyncService, AppUpdateService}`, `entity/appupdate/{AppRelease, AppPlatform}`, `repository/appupdate/AppReleaseRepository`, `dto/AppUpdateDtos`, controllers `AdminAppUpdateController`, `AppUpdateController`. `SecurityConfig` unchanged (`/api/admin/**` = ADMIN, rest authenticated).
- Routes: `POST /api/admin/app-updates/sync` (body `versionCode, minimumSupportedVersionCode, forceUpdate?, sha256?`; 201 created / 200 refreshed); `GET /api/app-updates/check?platform=ANDROID&currentVersionCode=N`; `GET /api/app-updates/download?...` -> 302 to GitHub. Contract: `docs/APP_UPDATES_API.md`.
- Decisions: GitHub `releases/latest` (unauthenticated, JDK HttpClient, 10 s timeouts, no redirects, 2 MB cap); GitHub digest preferred, else admin sha256 required; repeat sync of the same release refreshes, other conflicts/downgrades are 409; latest = highest stored versionCode; no release synced -> 200 no-update; URL allow-list `https://github.com/{owner}/{repo}/releases/download/{tag}/{asset}` checked at sync and at redirect; iOS -> 400.
- `RateLimitFilter`: 10th rule, sync 5/min per admin (per instance). Check/download are not rate limited (GET).
- Static `@Test` count 285 -> 318 (+33). Tests added (never run): `appupdate/{UpdatePolicyTest, DownloadUrlPolicyTest, GithubReleaseParserTest, AppUpdateSyncServiceTest, AppUpdateServiceTest}`; `RequestDtosHaveNoPrivilegeFieldsTest` lists `AppUpdateDtos.SyncReleaseRequest`. Not covered: SQL/constraints, real GitHub JSON, the security chain, JSON binding, redirect headers, rate limiter.
- Still to do after backend roadmap: consolidated Flutter integration guide and OpenAPI specification (user request; not part of 2C-5).
- No existing route or payload was changed.

## Milestone 3A state (implemented; static review only; NOT compiled, NOT run)
- Scope: Coach prompt context only. `service/CoachContextBuilder` rewritten in place (constructor now also takes `PlatformTransactionManager`; each section runs in its own read-only `TransactionTemplate`; failed section -> "unavailable" line, no failure of the request). `CoachService.SYSTEM_PROMPT` got 3 rules (use first name, do not ask for known data, unknown is not zero).
- Context adds: TODAY (UTC date), first name, latest weight (weight log, else profile), derived kcal target (4/4/9; no stored calorie target), TODAY SO FAR vs targets, SCHEDULED TODAY, WORKOUT ADHERENCE (7/30 days vs days/week), session duration and set counts. Windows: nutrition 7 d, weight 60 d, workout rows 30 d, detailed sessions 7 d (max 7).
- Not stored by the backend (so not sent): activity level, dietary preferences, meal items, body measurements.
- No endpoint/DTO/Flutter change. No migration. Docs: `docs/COACH_CONTEXT_3A.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3A.md`, `FORMA_AI_3A_REPORT.md`, `MILESTONE_3A_TO_3B_HANDOFF.md`.
- Tests added (never run): `CoachContextBuilderTest` (Mockito only). Topic keywords extended (session, streak, consisten, adheren, kcal) - `CoachContextTopicsTest` untouched.
- Next: 3B usage metering (see handoff). Run the 3A checklist first.

## Milestone 3B-1 state (implemented; static review only; NOT compiled, NOT run)
- Scope: per-provider-attempt actual token tracking in the existing `ai_usage_event` path. `TokenUsage` (ACTUAL/ESTIMATED/UNKNOWN, null = not reported), vendor parsing in `ai/provider/UsageParsers` (Groq/OpenRouter OpenAI-style; Gemini output = candidates + thoughts), `AiRouter` assigns `operation_id` + `attempt_seq` per attempt, `JpaAiUsageRecorder` idempotent on that pair.
- Migration 010 (nullable columns + unique index). `GET /api/coach/usage` gains additive `tokens` totals (ACTUAL only, today in coach.quota-timezone); quota semantics unchanged (message counts, no percentage).
- No pricing/cost/budgets/plan changes. Docs: `docs/AI_USAGE_TRACKING_3B1.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3B1.md`, `FORMA_AI_3B1_REPORT.md`, `FORMA_AI_3B1_TO_3B2_HANDOFF.md`.
- Tests added (never run): `UsageParsingTest`, `AttemptTrackingTest`, `JpaAiUsageRecorderTest`, `AiTokenUsageServiceTest`.
- Next: 3B-2 cost accounting.

## Milestone 3B-2 state (implemented; static review only; NOT compiled, NOT run)
- Per-attempt provider inference cost (USD, BigDecimal) frozen on `ai_usage_event` at insert: `cost_status` PROVIDER_REPORTED / CALCULATED / UNKNOWN (never zero) / NO_USAGE, plus rate snapshot, price version and billed token counts. Calculator `ai/cost/AiCostCalculator`; catalogue table `ai_model_price` (append-only versions, `AiPriceSeeder`); migration 011.
- Prices verified 2026-12-13: Gemini `gemini-3.5-flash-lite` $0.30/$0.03 cached/$2.50 (thinking included); OpenRouter `meta-llama/llama-3.3-70b-instruct:free` $0. Groq `llama-3.1-8b-instant` / `llama-3.3-70b-versatile`: no public price -> UNKNOWN. OpenRouter `usage.cost` parsed as provider-reported.
- Admin-only aggregates `AiCostReportService` (provider/model, feature, user, day, month, total); no endpoint, no user API change.
- Docs: `docs/AI_COST_ACCOUNTING_3B2.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3B2.md`, `FORMA_AI_3B2_REPORT.md`, `FORMA_AI_3B2_TO_3B3_HANDOFF.md`. Tests (never run): `AiCostCalculatorTest`, `CostPersistenceTest`, parsing additions.
- Next: 3B-3 shared spending protection (must treat UNKNOWN cost as potentially billable).

## Milestone 3B-3 state (implemented; JDK-level tests + local-PostgreSQL SQL check run; Maven NOT run)
- Durable, multi-instance-safe spend guard in front of every paid provider attempt (each fallback/retry): daily/monthly ceilings per provider and overall (USD), warning thresholds (default 70/85/95), hard stop at 100%. ENFORCE mode (default) denies paid attempts until `AI_BUDGET_DAILY_USD` and `AI_BUDGET_MONTHLY_USD` are set; `DEV_UNLIMITED` is the documented dev mode. Unknown price fails closed unless `RESERVE_FLAT` + explicit reserve.
- Lifecycle: reserve (one short REQUIRES_NEW tx, atomic conditional UPDATEs, committed before the provider call) -> settle with 3B-2 actual cost (release unused, record overrun) -> expiry recovery from `ai_usage_event`. Tables `ai_spend_period`, `ai_spend_reservation` (migration **012**; next free **013**).
- Router: `AiRouter` 7-arg constructor with `SpendGuard`; `AiUnavailableException.Reason.BUDGET_EXHAUSTED` (503, user quota refunded by existing paths); 429+`Retry-After` hard rest (`ProviderHealthTracker.markRateLimitedHard`); Free plan: per-attempt cap and no paid fallback after a throttle by default.
- Admin (ADMIN only, read-only): `GET /api/admin/ai-spend/{overview,periods,reservations}`.
- New env names: `AI_BUDGET_{MODE,TIMEZONE,DAILY_USD,MONTHLY_USD,WARN_PERCENTS,UNKNOWN_PRICE_POLICY,UNKNOWN_PRICE_RESERVE_USD,CHARS_PER_TOKEN,IMAGE_TOKENS,MESSAGE_TOKENS,RESERVATION_TTL_SECONDS,EXPIRED_NO_EVENT,REAP_BATCH,FREE_PLAN_MAX_ATTEMPT_USD,FREE_PAID_FALLBACK_AFTER_THROTTLE}` and `AI_BUDGET_{GROQ,OPENROUTER,GEMINI}_{DAILY,MONTHLY}_USD`.
- Tests: new `SpendGuardTest` (28), `AiRouterSpendTest` (8) PASSED in a JDK-only run (with the 20 existing `AiRouterTest`); `AiSpendAdminServiceTest` (4), `AdminSpendAccessTest` (3), `SpendDenialQuotaTest` (1) never run. SQL verified on throw-away local PostgreSQL 16 (`db/verification/`), incl. a 40-session race.
- Docs: `docs/AI_SPEND_PROTECTION_3B3.md`, `FORMA_AI_3B3_REPORT.md`, `FORMA_AI_3B3_TO_3C_HANDOFF.md`.
- Open: Groq unpriced (denied by default), Maven build never run since 3B-1, estimates heuristic, health state per instance, plan catalogue/`PREMIUM`->`PRO` is 3C.
- Next: 3C user-facing plan/quota design (must keep refund-on-global-denial).

## Milestone 3C-1 state (implemented; migration SQL-verified on local PostgreSQL 16; Maven/JUnit NOT run)
- Customer plans: `FREE` (Forma Free), `PRO` (Forma Pro, formerly internal `PREMIUM`), `MAX` (Forma Max: reserved, inactive, not purchasable, NO entitlements). `USER`/`ADMIN` stay roles; nothing links role and plan; no automatic MAX.
- Catalogue: table `plan_catalogue` (entity `entity/subscription/PlanDefinition`, repo `PlanDefinitionRepository`, read service `service/PlanCatalogueService`, insert-if-missing seeder `service/PlanCatalogueSeeder` using `plans.seed.*`) with code, display name, description, active, public_visible, purchasable, display_order, currency, monthly/annual price, timestamps; CHECK: inactive plan cannot be public/purchasable. Seed: FREE 0/0, PRO EGP 149 / 1490, MAX inactive no price. `plan_entitlement` table + entity created EMPTY for 3C-2/3C-3 (unused).
- Code: `UserPlan{FREE,PRO}` (MAX deliberately not an enum value; stored MAX/unknown -> FREE), `entity/identity/PlanCodes` (normalize PREMIUM->PRO, `isPro`, `toUserPlan`), `User.hasStoredPro/grantPro/revokePro` (renamed; always writes `PRO`), `AdminQueryRepository` matches `PRO` and legacy `PREMIUM`, admin plan filter accepts PREMIUM as alias, `AuditView` maps legacy audit text to PRO.
- Migration **013_plan_catalogue_and_pro_rename.sql** (next free number **014**): creates catalogue/entitlement tables + seed, `users.subscription_plan` and `subscription_request.requested_plan` PREMIUM->PRO (expiries/status/timestamps untouched), widens `ck_subreq_plan` to PRO+PREMIUM, in-script fingerprint check (rollback on mismatch). `subscription_audit`, `ai_usage_event`, `ai_job`, usage/redemption tables untouched. Deploy code first, then run 013. See `docs/PLAN_CATALOGUE_AND_PRO_MIGRATION_3C1.md`.
- Config: env `*_PRO_*` primary, `*_PREMIUM_*` fallback (property keys `coach.premium.*` unchanged); new `PLANS_SEED_CURRENCY|PRO_MONTHLY_PRICE|PRO_ANNUAL_PRICE`.
- API: plan strings in responses are now `"PRO"` (was `"PREMIUM"`); admin JSON field names (`premiumActive`...) unchanged.
- Verification: `db/verification/3c1_premium_to_pro_check.sql` PASSED on throw-away PostgreSQL 16.15 (migrations 005/006/008 + 013 twice; expiry, request history, audit rows, role independence, catalogue, constraints). Maven could not download dependencies in the sandbox, so `mvn test` was NOT run; the Spring code was not compiled. Only `PlanCodes`/`UserPlan` were compiled with javac and exercised (passed). New JUnit (never run): `PlanCatalogueTest` (12) + 1 in `SubscriptionServiceTest`; static `@Test` count 419 -> 432.
- Not implemented (by scope): token quotas, credits, spend/usage changes, annual lifecycle, payments, Flutter/Angular, MAX entitlements, plan management API.
- Docs: `FORMA_AI_3C1_REPORT.md`, `FORMA_AI_3C1_TO_3C2_HANDOFF.md`, `docs/PLAN_CATALOGUE_AND_PRO_MIGRATION_3C1.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C1.md`.
- Next: 3C-2 (quotas/credits) per the handoff.

## Milestone 3C-2A state (implemented; Maven/JUnit and migration 014 NOT run)
- Configurable AI entitlements per plan: table `plan_ai_entitlement` (migration **014**, next free **015**), entity `PlanAiEntitlement`, `FeatureAccess{DISABLED,LIMITED,ENABLED}`, repo `PlanAiEntitlementRepository`, read service `PlanEntitlementService.find/findEffective` (row enabled AND catalogue plan active; PREMIUM->PRO; MAX/unknown -> empty), insert-if-missing `PlanEntitlementSeeder` (`@Order(20)`, after `PlanCatalogueSeeder` `@Order(10)`; props `plans.seed.ai.*`, env `PLANS_SEED_AI_*`).
- Fields: monthly total tokens, optional input/output tokens, monthly cost budget USD (BigDecimal), coach/workout/nutrition/food-image access, enabled, timestamps. FK + CHECKs in SQL.
- PROVISIONAL defaults (unreviewed vs provider prices, no profitability claim): FREE 60,000 tokens / USD 0.02, PRO 400,000 / USD 0.35; coach ENABLED both; workout+nutrition LIMITED (FREE) / ENABLED (PRO); food image LIMITED both. MAX: no row, still inactive. Roles independent of plan.
- NOTHING enforces or meters these values; existing `coach.*` / `coach.image.*` quotas are the only enforced limits. Cost budget is stored only (no monthly per-user cost sum; Groq unpriced). 3C-1 `plan_entitlement` key/value table remains empty/unused.
- Tests: `PlanEntitlementTest` (Mockito, written, never executed). Docs: `docs/PLAN_AI_ENTITLEMENTS_3C2A.md`, `FORMA_AI_3C2A_REPORT.md`, `FORMA_AI_3C2A_TO_3C2B_HANDOFF.md`.
- Next: 3C-2B (usage ledger, reservation/refund, enforcement) per the handoff.

## Milestone 3C-2B state (implemented; Maven/JUnit, migration 015 and `db/verification/3c2b_ledger_check.sql` NOT run)
- Table `ai_usage_ledger` (migration **015**, next free **016**), entity `entity/common/AiUsageLedger`, `AiUsageLedgerRepository`, `service/AiUsageLedgerService` + `AiUsageLedgerPeriods`. One row per user per month, unique `(user_id, period_start)`, period `[start, end)` in `coach.quota-timezone` (default UTC), `timestamptz`.
- Derived from `ai_usage_event` (no second tracking). USER dimension (tokens, completed/unmetered operations) = first SUCCESS attempt per `operation_id`, ACTUAL usage only, so retries/fallbacks never double-charge. PROVIDER dimension (attempts, `provider_cost_usd`, `unknown_cost_attempts`) = every attempt incl. failed billable; UNKNOWN cost counted, never zero (cost is a floor).
- Writes: race-safe `insert ... on conflict do nothing`; `refreshUser` / `refreshAllUsers` = one DB-side aggregate upsert with SET (idempotent; also the backfill). Not live: callers refresh before reading. No controller/API, no enforcement, no reservation fields, no limits.
- Excluded rows: no `user_id`, no `operation_id` (pre-3B-1). Missing in the source: a user-request id above `operation_id` (repair/summary router calls count as separate operations). `COACH_SUMMARY` currently included in user tokens.
- Tests (all NOT RUN): `AiUsageLedgerTest` (mocks), SQL check `db/verification/3c2b_ledger_check.sql`. Docs: `docs/AI_USAGE_LEDGER_3C2B.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C2B.md`.
- Next: 3C-2C (reservations) per `FORMA_AI_3C2B_TO_3C2C_HANDOFF.md`.

## Milestone 3C-2C state (implemented; Maven/JUnit, migration 016, `3c2c_reservation_check.sql` and the two-session race NOT run)
- Migration **016** (next free **017**): `ai_usage_ledger.pending_tokens/pending_cost_usd` (default 0, CHECK >= 0) + table `ai_quota_reservation` (user, ledger = user+month, feature, reserved tokens/USD, `RESERVED|RELEASED|SETTLED`, optional idempotency key `UNIQUE(user_id, key)`, created/expires/closed). Entity `entity/common/AiQuotaReservation`, repo `AiQuotaReservationRepository`, service `AiQuotaReservationService` (+ `AiQuotaException`), `AiQuotaReservationReaper`.
- `reserve`: effective plan -> `PlanEntitlementService.findEffective` -> `PlanAiEntitlement.accessFor(feature)` (DISABLED/unknown refused; MAX never entitled) -> ledger getOrCreate -> insert reservation -> ledger `refresh` -> ONE atomic conditional UPDATE (`used + pending + req <= limit` for tokens AND cost; 0 rows = refused, exception rolls the insert back). One short transaction, committed before any provider call; no Java locks; lock order reservation -> ledger.
- `release`: status-gated, owner-only, idempotent; `find` owner-scoped. Expiry: reaper on existing `@Scheduled` (60 s, batch 50, one tx per reservation, gate `status='RESERVED' AND expires_at <= now`; `reapOnce` explicit). TTL 300 s. Cost: caller max USD; null -> `ai.quota.fallback-reserve-usd` (default empty = reject); never zero; round up.
- 3C-2A/2B touch-ups: `PlanAiEntitlement.accessFor`; `AiUsageLedger` pending fields + DB column defaults (needed for `ddl-auto=update`).
- NOT done: no AI feature calls it, no settlement/reconciliation (3C-2D), no sub-allowance enforcement, no limit changes, no API. `SETTLED` exists but nothing sets it.
- Tests (NOT RUN): `AiQuotaReservationTest` (mocks; threaded test = emulation only), `db/verification/3c2c_reservation_check.sql`. Docs: `docs/AI_QUOTA_RESERVATION_3C2C.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C2C.md`.
- Next: 3C-2D (settlement + pipeline integration) per `FORMA_AI_3C2C_TO_3C2D_HANDOFF.md`.

## Milestone 3C-2D state (implemented; Maven/JUnit, migration 017 and `3c2d_settlement_check.sql` NOT run)
- Migration **017** (next free **018**): settlement metadata on `ai_quota_reservation` (operation_id, outcome SUCCESS|FAILED_BILLABLE, usage_accuracy, cost_status, actual_* and delta/released/overage columns, provider_attempts; NULL = unknown), `UNIQUE(user_id, operation_id)`, `CHECK overage >= 0`. No ledger change.
- `AiQuotaReservationService.settle(user, id, SettlementRequest)`: owner-scoped; needs stored usage events for the operation (success needs a SUCCESS attempt, failed none); ONE status-gated UPDATE `RESERVED -> SETTLED`; ledger of the reservation's own month re-derived from `ai_usage_event` (3C-2B SET refresh; settlement never adds usage to the ledger); full reserved pending subtracted; one short transaction, rollback on any failure. Repeat = stored result (`replayed`), other operation = `SETTLEMENT_CONFLICT`, released/expired = `RESERVATION_RELEASED`, same operation on another reservation = `DUPLICATE_OPERATION`.
- Reconciliation: token/cost delta, unused released, overage recorded (never truncated/rejected; WARN log; `findOverages`), next `reserve` refused by the existing limit check. Failed billable: user tokens 0 (3C-2B policy), provider cost kept in `provider_cost_usd`. Unknown/estimated usage or cost = NULL, whole reservation released (documented floor). `releaseUnused` = `release`. Reaper unchanged and compatible (status gate).
- Constructor of `AiQuotaReservationService` gained `AiUsageEventRepository`; `AiUsageEventRepository` gained 2 derived queries; `AiQuotaException.Reason` gained 6 values.
- Tests (NOT RUN): `AiQuotaSettlementTest` (mocks; the threaded test emulates the status gate), `db/verification/3c2d_settlement_check.sql`. Docs: `docs/AI_QUOTA_SETTLEMENT_3C2D.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C2D.md`.
- NOT done: no AI feature calls reserve/settle (3C-2E), no user-facing API, no sub-allowances.
- Next: 3C-2E per `FORMA_AI_3C2D_TO_3C2E_HANDOFF.md`.

## Milestone 3C-2E state (implemented; NOT compiled, NOT run: no Maven/Spring jars in the sandbox)
- `ai/quota/QuotaEnforcingAiGateway` is the `@Primary` `AiGateway` (`AiQuotaConfig`), wrapping the scheduled gateway (no longer `@Primary`). Every Coach chat, conversation (incl. structured workout/nutrition plans and repair calls), summary and food-analysis call goes through it: estimate -> `reserve` (own tx, BEFORE queue/provider; refusal = `AiQuotaException`) -> delegate with the same `operationId` (`CallContext` gained optional `operationId`; router uses it) -> `settle` (success) / `settle(failedOperation)` (attempts stored) / `releaseUnused` (none stored). One `generate` call = one operation = one reservation. Settlement errors never change the answer and never release/fake: reservation stays RESERVED for the reaper.
- Estimate: tokens = input x `ai.quota.reserve-safety-factor` (1.25) + maxOutputTokens; cost = sum of the first `ai.max-candidate-attempts` candidates' `SpendEstimator` worst cases x factor; any unpriced candidate -> cost null (3C-2C fallback/reject); zero-priced -> 1e-10.
- `GlobalExceptionHandler` maps `AiQuotaException`: 403 `AI_FEATURE_DISABLED`, 429 `AI_QUOTA_EXHAUSTED` (tokens and cost, same code), 503 `AI_UNAVAILABLE`, 401. `ErrorResponse` gained optional `code` and `usage`.
- `GET /api/coach/usage` keeps all fields and adds `monthly` (`MonthlyUsage`, token numbers only, from `AiQuotaUsageService`). `AiUsageEventRepository.operationCost` added.
- Structured plan features: only `COACH_WORKOUT_PLAN` / `COACH_NUTRITION_PLAN` via conversations exist as AI operations; `WorkoutPlanService` does not call AI.
- Tests (NOT RUN): `QuotaEnforcingAiGatewayTest`, `AiQuotaUsageServiceTest`, `AiQuotaErrorMappingTest`. Docs: `docs/AI_QUOTA_INTEGRATION_3C2E.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C2E.md`.
- 3C-2 is functionally complete pending local verification (compile, `mvn test`, migrations 014-017, SQL checks, two-session race).

## Milestone 3C-3A state (implemented; NOT compiled, NOT run)
- Migration **018** (next free **019**): table `subscription_term` (interval MONTHLY|ANNUAL|CUSTOM, status ACTIVE|EXPIRED|CANCELED, source ADMIN|REQUEST_APPROVAL|REDEMPTION|PURCHASE|LEGACY, period start/end, activated/canceled, price snapshot + currency), FKs, CHECKs, partial unique index (one ACTIVE per user), idempotent backfill of one CUSTOM term per stored PRO/PREMIUM user (expiry copied exactly, price NULL, source from latest audit action). `users`, audit, requests, redemption untouched.
- `SubscriptionTerm` (immutable entity), `SubscriptionTermRepository`, `SubscriptionTermService` (calendar `periodEnd` anchored, `newTerm` with catalogue price snapshot, `newCustomTerm`; inactive plans like MAX rejected). Not wired into admin/approval/redemption flows (3C-3B). `users.subscription_*` remains the effective-plan source.
- Tests (NOT RUN): `SubscriptionTermTest`. Docs: `docs/SUBSCRIPTION_TERMS_3C3A.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C3A.md`.
- Next: 3C-3B per `FORMA_AI_3C3A_TO_3C3B_HANDOFF.md`.

## Milestone 3C-3B state (implemented; NOT compiled, NOT run: no Maven/Spring jars, no PostgreSQL)
- Migration **019** (next free **020**): `subscription_audit` + nullable `term_id`, `billing_interval`, `price_amount`, `price_currency`; action `PLAN_CHANGED` allowed (Hibernate enum CHECK dropped as in 008).
- `service/SubscriptionLifecycleService` is the single writer of term + `users.subscription_*` + audit (`activate`, `grantOrExtend`, `extend`, `changePlan`, `deactivate`; all `@Transactional(MANDATORY)`, user row lock first, superseded term flushed before the new insert). `SubscriptionService` keeps validation/date rules and HTTP contracts and delegates (constructor now takes the lifecycle instead of the audit repository). `RedemptionCodeService` unchanged.
- Policies: plan change immediate, no proration, old term CANCELED and kept; extension moves the same term's end (snapshot untouched); sources PURCHASE/LEGACY refused; MAX/FREE/unknown plans refused; `users.*` still the effective-plan source; no scheduler (lazy closing of stale ACTIVE terms).
- Tests (NOT RUN): `SubscriptionLifecycleTest` (10) + `LifecycleTestSupport`; two existing tests' constructor lines updated. Docs: `docs/SUBSCRIPTION_LIFECYCLE_3C3B.md`, `docs/LOCAL_VERIFICATION_CHECKLIST_3C3B.md`.
- Next: 3C-3C per `FORMA_AI_3C3B_TO_3C3C_HANDOFF.md`.

## Vercel startup audit (Dec 2026) (static review only; Maven/Docker/Vercel NOT RUN)
- Symptom: Vercel `could not connect to $PORT=80` (~28.5 s window). Finding: not a hang; cold start exceeds the window on a 1 vCPU function. Spring Boot binds the port after all beans; runners/@Scheduled are after the bind and are not the cause. Evidence and timeline: `docs/VERCEL_STARTUP_AUDIT.md`.
- Changes: `JAVA_OPTS` (C1-only JIT + serial GC) in `Dockerfile` and `Dockerfile.vercel`; `application.properties`: `ddl-auto=${JPA_DDL_AUTO:update}`, `spring.data.jpa.repositories.bootstrap-mode=${JPA_BOOTSTRAP_MODE:default}` (both default to the old behaviour), `logging.level.org.hibernate.orm.connections.pooling=WARN`. No Java source changed.
- Security: the JDBC URL (with credentials) was logged by Hibernate at INFO; the database password must be rotated and moved out of `DATABASE_URL` (see the audit doc). Never paste log exports containing the URL.
- Open: whether the flags alone are enough is unmeasured; next steps `JPA_BOOTSTRAP_MODE=deferred` (Preview first) and `JPA_DDL_AUTO=none` after a `validate` run, per the audit doc.

## AI backend readiness (MAX plan) - addendum
* MAX is now an internal, admin-assigned paid tier (migration 021): hidden, not purchasable, price 0.00, AI entitlement 1,200,000 tokens / USD 1.05 per month, all features ENABLED, higher coach/image limits (provisional, about 3x PRO). Details, grant procedure and the AI configuration audit: `docs/AI_PLANS_AND_ENTITLEMENTS.md`.
* `UserPlan` = FREE, PRO, MAX with `isPaid()`. The lifecycle service accepts paid tiers; non-purchasable plans are ADMIN-only; expired MAX falls back to FREE through the existing sweep.
* Production blocker still open outside code: set `AI_BUDGET_DAILY_USD` and `AI_BUDGET_MONTHLY_USD` (ENFORCE mode).
