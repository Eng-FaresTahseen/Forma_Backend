# MILESTONE 2C-2 REPORT - USER/ADMIN roles, secure bootstrap, authorization foundation

**Verification status: `NOT RUN - explicitly skipped at the user's request`** for Maven compile/test/package, Docker build, PostgreSQL, migration execution, Spring startup, provider calls and Vercel.
Nothing here is known to compile. Work done: reading the source, writing code/tests/docs, a brace/unused-import sanity script, a manual read-through.
Scope kept to 2C-2: no dashboard, user management, subscriptions, support or app updates; the 2C-1 scheduler was not touched.

## 1. Audit findings (the ZIP is authoritative)
- `User` (`users` table): no role. `getEffectivePlan()` maps `subscription_plan`/`subscription_expires_at` to `FREE`/`PREMIUM`; expired Premium = FREE.
- Auth: `AuthService` signup/login/refresh/logout/me; access JWT = subject, iat, exp (HS256, `JwtService`); refresh tokens random, stored as SHA-256 in `refresh_tokens`, rotated, reuse revokes all. Unchanged.
- `JwtAuthenticationFilter` authenticated any valid token with **empty authorities** (even a token of a deleted account). `SecurityConfig`: stateless, CSRF off, form/basic off, 401/403 handlers write `{"status","error","message"}`; public = `POST /api/auth/{signup,login,logout,refresh}` + `GET /`; `RateLimitFilter` after the JWT filter (needs the principal to be the user-id `String`).
- No `/api/admin` route and no role field existed. Spring Boot's default in-memory user (generated password in the log) was auto-configured; unreachable over HTTP but present.
- Mass assignment: every `@RequestBody` is a DTO (signup, login, refresh, logout, onboarding, chat, conversations, groups, nutrition, weight, workouts); none can carry role/plan; no entity is bound. The only profile write is `POST /api/profile/onboarding`.
- Discrepancies with notes: handoff asked to run `mvn test` + checklist before 2C-2 - the user chose to proceed, so 2C-1 is **still unverified** (recorded in the ledger). Migrations 001-003, `docs/COACH_API.md` and older reports remain absent from the ZIP (as in 2C-1). `Dockerfile` Java 27 vs pom Java 21 unchanged.

## 2. Decisions
| Topic | Decision | Why |
|---|---|---|
| Roles | `USER`, `ADMIN` only; `ROLE_USER`/`ROLE_ADMIN` | required |
| Where the role lives | `users.role`, enum STRING, no setter | cannot be bound from input |
| Role in JWT vs DB | **DB per request**, JWT unchanged | immediate demotion; old tokens safe; no stale-admin window (trade-off table in `docs/ROLES_AND_ADMIN.md`) |
| Old tokens | work, get the account's current role | never implicitly ADMIN: ADMIN only if the DB says so |
| Deleted account | 401 | token alone no longer proves a live account |
| DB error in filter | 503 JSON | do not make the app log users out during an outage |
| Admin rule | URL rule `/api/admin/**` -> `hasRole("ADMIN")` in `SecurityConfig` | handled in the filter chain with the existing 401/403 shapes; method security would hit the generic `Exception` handler (500) |
| First admin | env `FORMA_BOOTSTRAP_ADMIN_USER_ID` = UUID of an existing account; startup only; only while no admin exists; atomic SQL | server-generated id cannot be chosen by an attacker (an email could); one-time by construction; no secret to leak |
| Signup | always USER; `@JsonIgnoreProperties(ignoreUnknown=true)` | deterministic "ignored", independent of Jackson defaults |
| Generated password user | `UserDetailsService` bean that never returns a user | makes Boot back off its default user |
| `/api/admin/me` | added (self data + role + effective plan) | verifies identity/role; no metrics |

## 3. Files
**Created (main):** `entity/identity/UserRole.java`, `security/{UserRoleResolver, DbUserRoleResolver, AdminBootstrap}.java`, `dto/AdminDtos.java`, `service/AdminService.java`, `controller/AdminController.java`, `db/migrations/005_user_roles.sql`, `docs/ROLES_AND_ADMIN.md`, `docs/FORMA_MILESTONE_2C3_PROMPT.md`.
**Modified (main):** `entity/identity/User.java` (+`role`, `getRole()`), `repository/identity/UserRepository.java` (+`findRoleNameById`, `existsByRole`, `promoteToAdminIfNoAdmin`), `security/JwtAuthenticationFilter.java` (authorities from DB), `config/SecurityConfig.java` (admin rule, filter wiring, `UserDetailsService` bean), `exception/GlobalExceptionHandler.java` (+`AccessDeniedException` -> 403), `dto/SignupRequest.java` (annotation + comment), `resources/application.properties` (+`forma.bootstrap-admin.user-id`), `.env.example`.
**Created (tests, not run):** `security/JwtAuthenticationFilterTest` (7), `security/AdminBootstrapTest` (7), `service/AuthServiceRoleTest` (3), `security/RequestDtosHaveNoPrivilegeFieldsTest` (1). No existing test edited; existing tests do not construct `JwtAuthenticationFilter`.
**Docs/state:** `LOCAL_VERIFICATION_CHECKLIST.md` (2C-2 section), `FORMA_PROJECT_STATE.md`, this report, `MILESTONE_2C2_TO_2C3_HANDOFF.md`.

## 4. Schema
`db/migrations/005_user_roles.sql` (idempotent): `ADD COLUMN IF NOT EXISTS role varchar(16)`, backfill `USER`, default `'USER'`, `NOT NULL`, `ck_users_role CHECK (role IN ('USER','ADMIN'))`, partial index `idx_users_admin`. Entity: `@Enumerated(STRING) @Column(name="role", nullable=false, length=16, columnDefinition="varchar(16) not null default 'USER'")`. Both orders (deploy first / script first) are intended to work. Next migration number: 006.

## 5. API / contracts
- New: `GET /api/admin/me` (ADMIN) -> 200 `{id, publicId, name, email, role, plan}`; USER 403; anonymous 401.
- Rule: everything under `/api/admin/**` is ADMIN-only (also `/api/admin` and `/api/admin/`).
- Unchanged: signup/login/refresh/logout/me request and response bodies, all user routes, 401/403 JSON shapes. Added behaviours: token of a deleted account -> 401; filter-level DB failure -> 503 JSON; controller-thrown `AccessDeniedException` -> 403.
- Config: `FORMA_BOOTSTRAP_ADMIN_USER_ID` (optional, empty = off). No new dependency.

## 6. Requirement check
| Requirement | Met by | Verified |
|---|---|---|
| Audit auth/token lifecycle | section 1 | static |
| USER/ADMIN, safe backfill | enum + migration 005 | static |
| Signup always USER; no self-promotion | no setter, DTO annotation, DTO guard test | static; tests not run |
| Plan separate from role | no change to plan code; `/api/admin/me` shows both | static |
| Role-loading decision documented | `docs/ROLES_AND_ADMIN.md` section 2 | static |
| Old JWT never ADMIN implicitly | filter ignores token content for role | filter test written, not run |
| Secure first admin | `AdminBootstrap` | tests written, not run; SQL not executed |
| `/api/admin/**` ADMIN-only, 401/403 shapes kept | `SecurityConfig` | **not verified** (no chain test; checklist 6) |
| No generated-password path | `UserDetailsService` bean | **not verified** (checklist 3) |
| Mass-assignment check | audit + guard test | static |
| Docs + focused tests | done, not run | - |

## 7. Risks and limitations
- **Not compiled.** Likeliest problems: native `SELECT EXISTS(...)` boolean mapping in `existsByRole`; `@Modifying` native `UPDATE` returning `int`; `columnDefinition` + `@Enumerated` with ddl-auto on an existing table (script 005 is the fallback); the `UserDetailsService` bean interacting with Boot 4 auto-configuration.
- +1 PK read per authenticated request (intentional; no cache, so revocation is immediate).
- `existsByRole` + `existsById` + promote are separate statements; the promote statement itself is the atomic guard.
- With no admin left, a still-set `FORMA_BOOTSTRAP_ADMIN_USER_ID` re-promotes at the next start (break-glass); remove the variable after use.
- A second admin can only be added with SQL until 2C-3 builds user management. No change-password endpoint exists (not added).
- Real route authorization (401/403/200) has no automated test; it needs the checklist (running app).

## 8. Commands NOT run
`mvn -B clean test`, `mvn clean package`, `docker build`, running `005_user_roles.sql`, starting the app, any HTTP call. All: `NOT RUN - explicitly skipped at the user's request`.

## 9. Delivered ZIP contents (`Forma_Backend_Milestone_2C2_Source.zip`, no .env/.git/target)
```
.env.example
Dockerfile
Dockerfile.vercel
FORMA_PROJECT_STATE.md
LOCAL_VERIFICATION_CHECKLIST.md
MILESTONE_2B_TO_2C_HANDOFF.md
MILESTONE_2C1_REPORT.md
MILESTONE_2C1_TO_2C2_HANDOFF.md
MILESTONE_2C2_REPORT.md
MILESTONE_2C2_TO_2C3_HANDOFF.md
db/migrations/004_ai_job_scheduler.sql
db/migrations/005_user_roles.sql
docs/AI_SCHEDULER.md
docs/FORMA_MILESTONE_2C2_PROMPT.md
docs/FORMA_MILESTONE_2C3_PROMPT.md
docs/ROLES_AND_ADMIN.md
pom.xml
src/main/java/com/ft/forma/FormaApplication.java
src/main/java/com/ft/forma/ai/AiCapability.java
src/main/java/com/ft/forma/ai/AiGateway.java
src/main/java/com/ft/forma/ai/AiMessage.java
src/main/java/com/ft/forma/ai/AiProvider.java
src/main/java/com/ft/forma/ai/AiProviderException.java
src/main/java/com/ft/forma/ai/AiProviderType.java
src/main/java/com/ft/forma/ai/AiRequest.java
src/main/java/com/ft/forma/ai/AiResponse.java
src/main/java/com/ft/forma/ai/AiRouter.java
src/main/java/com/ft/forma/ai/AiUnavailableException.java
src/main/java/com/ft/forma/ai/AiUsageRecorder.java
src/main/java/com/ft/forma/ai/CapabilityDetector.java
src/main/java/com/ft/forma/ai/Conversation.java
src/main/java/com/ft/forma/ai/FailureKind.java
src/main/java/com/ft/forma/ai/HttpTransport.java
src/main/java/com/ft/forma/ai/ImageInput.java
src/main/java/com/ft/forma/ai/ModelSpec.java
src/main/java/com/ft/forma/ai/ProviderHealthTracker.java
src/main/java/com/ft/forma/ai/RoutingTable.java
src/main/java/com/ft/forma/ai/config/AiConfig.java
src/main/java/com/ft/forma/ai/config/AiSchedulerConfig.java
src/main/java/com/ft/forma/ai/config/JpaAiUsageRecorder.java
src/main/java/com/ft/forma/ai/provider/GeminiProvider.java
src/main/java/com/ft/forma/ai/provider/GroqProvider.java
src/main/java/com/ft/forma/ai/provider/JdkHttpTransport.java
src/main/java/com/ft/forma/ai/provider/OpenAiCompatibleProvider.java
src/main/java/com/ft/forma/ai/provider/OpenRouterProvider.java
src/main/java/com/ft/forma/ai/scheduler/AiJobQueuePolicy.java
src/main/java/com/ft/forma/ai/scheduler/AiJobStatus.java
src/main/java/com/ft/forma/ai/scheduler/AiSchedulerSettings.java
src/main/java/com/ft/forma/ai/scheduler/PostgresTicketStore.java
src/main/java/com/ft/forma/ai/scheduler/ScheduledAiGateway.java
src/main/java/com/ft/forma/ai/scheduler/TicketStore.java
src/main/java/com/ft/forma/config/JsonSupport.java
src/main/java/com/ft/forma/config/PasswordEncoderConfig.java
src/main/java/com/ft/forma/config/SecurityConfig.java
src/main/java/com/ft/forma/controller/AdminController.java
src/main/java/com/ft/forma/controller/AuthController.java
src/main/java/com/ft/forma/controller/CoachController.java
src/main/java/com/ft/forma/controller/GroupController.java
src/main/java/com/ft/forma/controller/HelloController.java
src/main/java/com/ft/forma/controller/NutritionController.java
src/main/java/com/ft/forma/controller/ProfileController.java
src/main/java/com/ft/forma/controller/ProgressController.java
src/main/java/com/ft/forma/controller/WorkoutController.java
src/main/java/com/ft/forma/dto/AdminDtos.java
src/main/java/com/ft/forma/dto/AuthResponse.java
src/main/java/com/ft/forma/dto/CoachConversationDtos.java
src/main/java/com/ft/forma/dto/CoachData.java
src/main/java/com/ft/forma/dto/CoachDtos.java
src/main/java/com/ft/forma/dto/ErrorResponse.java
src/main/java/com/ft/forma/dto/FoodAnalysisDtos.java
src/main/java/com/ft/forma/dto/GroupDtos.java
src/main/java/com/ft/forma/dto/LoginRequest.java
src/main/java/com/ft/forma/dto/LogoutRequest.java
src/main/java/com/ft/forma/dto/NutritionDtos.java
src/main/java/com/ft/forma/dto/ProfileDtos.java
src/main/java/com/ft/forma/dto/ProgressDtos.java
src/main/java/com/ft/forma/dto/RefreshTokenRequest.java
src/main/java/com/ft/forma/dto/SignupRequest.java
src/main/java/com/ft/forma/dto/StructuredDtos.java
src/main/java/com/ft/forma/dto/UserDto.java
src/main/java/com/ft/forma/dto/WorkoutDtos.java
src/main/java/com/ft/forma/dto/workout/SessionRow.java
src/main/java/com/ft/forma/entity/coach/CoachConversation.java
src/main/java/com/ft/forma/entity/coach/CoachMessage.java
src/main/java/com/ft/forma/entity/common/AiJob.java
src/main/java/com/ft/forma/entity/common/AiUsageEvent.java
src/main/java/com/ft/forma/entity/common/CoachUsage.java
src/main/java/com/ft/forma/entity/common/IdempotencyRecord.java
src/main/java/com/ft/forma/entity/common/ImageUsage.java
src/main/java/com/ft/forma/entity/identity/Profile.java
src/main/java/com/ft/forma/entity/identity/RefreshToken.java
src/main/java/com/ft/forma/entity/identity/User.java
src/main/java/com/ft/forma/entity/identity/UserPlan.java
src/main/java/com/ft/forma/entity/identity/UserRole.java
src/main/java/com/ft/forma/entity/identity/enums/EquipmentEnum.java
src/main/java/com/ft/forma/entity/identity/enums/ExperienceEnum.java
src/main/java/com/ft/forma/entity/identity/enums/GenderEnum.java
src/main/java/com/ft/forma/entity/identity/enums/GoalEnum.java
src/main/java/com/ft/forma/entity/nutrition/NutritionGoal.java
src/main/java/com/ft/forma/entity/nutrition/NutritionLog.java
src/main/java/com/ft/forma/entity/progress/WeightLog.java
src/main/java/com/ft/forma/entity/social/CrewGroup.java
src/main/java/com/ft/forma/entity/social/GroupMember.java
src/main/java/com/ft/forma/entity/social/PointEvent.java
src/main/java/com/ft/forma/entity/workout/WorkoutDay.java
src/main/java/com/ft/forma/entity/workout/WorkoutExercise.java
src/main/java/com/ft/forma/entity/workout/WorkoutLog.java
src/main/java/com/ft/forma/entity/workout/WorkoutPlan.java
src/main/java/com/ft/forma/entity/workout/WorkoutSet.java
src/main/java/com/ft/forma/exception/GlobalExceptionHandler.java
src/main/java/com/ft/forma/logic/DayCodec.java
src/main/java/com/ft/forma/logic/DayNamer.java
src/main/java/com/ft/forma/logic/ExerciseCatalog.java
src/main/java/com/ft/forma/logic/ImageRejectedException.java
src/main/java/com/ft/forma/logic/ImageValidator.java
src/main/java/com/ft/forma/logic/NutritionCalculator.java
src/main/java/com/ft/forma/logic/PlanGenerator.java
src/main/java/com/ft/forma/logic/StatsCalculator.java
src/main/java/com/ft/forma/logic/StructuredOutputParser.java
src/main/java/com/ft/forma/logic/StructuredTextRenderer.java
src/main/java/com/ft/forma/repository/coach/CoachConversationRepository.java
src/main/java/com/ft/forma/repository/coach/CoachMessageRepository.java
src/main/java/com/ft/forma/repository/common/AiJobRepository.java
src/main/java/com/ft/forma/repository/common/AiUsageEventRepository.java
src/main/java/com/ft/forma/repository/common/CoachUsageRepository.java
src/main/java/com/ft/forma/repository/common/IdempotencyRecordRepository.java
src/main/java/com/ft/forma/repository/common/ImageUsageRepository.java
src/main/java/com/ft/forma/repository/identity/ProfileRepository.java
src/main/java/com/ft/forma/repository/identity/RefreshTokenRepository.java
src/main/java/com/ft/forma/repository/identity/UserRepository.java
src/main/java/com/ft/forma/repository/nutrition/NutritionGoalRepository.java
src/main/java/com/ft/forma/repository/nutrition/NutritionLogRepository.java
src/main/java/com/ft/forma/repository/progress/WeightLogRepository.java
src/main/java/com/ft/forma/repository/social/CrewGroupRepository.java
src/main/java/com/ft/forma/repository/social/GroupMemberRepository.java
src/main/java/com/ft/forma/repository/social/PointEventRepository.java
src/main/java/com/ft/forma/repository/workout/WorkoutDayRepository.java
src/main/java/com/ft/forma/repository/workout/WorkoutExerciseRepository.java
src/main/java/com/ft/forma/repository/workout/WorkoutLogRepository.java
src/main/java/com/ft/forma/repository/workout/WorkoutPlanRepository.java
src/main/java/com/ft/forma/repository/workout/WorkoutSetRepository.java
src/main/java/com/ft/forma/security/AdminBootstrap.java
src/main/java/com/ft/forma/security/CurrentUser.java
src/main/java/com/ft/forma/security/DbUserRoleResolver.java
src/main/java/com/ft/forma/security/JwtAuthenticationFilter.java
src/main/java/com/ft/forma/security/RateLimitFilter.java
src/main/java/com/ft/forma/security/UserRoleResolver.java
src/main/java/com/ft/forma/service/AdminService.java
src/main/java/com/ft/forma/service/AuthService.java
src/main/java/com/ft/forma/service/CoachContextBuilder.java
src/main/java/com/ft/forma/service/CoachConversationService.java
src/main/java/com/ft/forma/service/CoachConversationStore.java
src/main/java/com/ft/forma/service/CoachPlans.java
src/main/java/com/ft/forma/service/CoachPrompts.java
src/main/java/com/ft/forma/service/CoachQuotaService.java
src/main/java/com/ft/forma/service/CoachService.java
src/main/java/com/ft/forma/service/FoodAnalysisService.java
src/main/java/com/ft/forma/service/GeminiKeyPool.java
src/main/java/com/ft/forma/service/GroupService.java
src/main/java/com/ft/forma/service/IdempotencyService.java
src/main/java/com/ft/forma/service/ImageQuotaService.java
src/main/java/com/ft/forma/service/JwtService.java
src/main/java/com/ft/forma/service/NutritionService.java
src/main/java/com/ft/forma/service/ProfileService.java
src/main/java/com/ft/forma/service/ProgressService.java
src/main/java/com/ft/forma/service/WorkoutLogService.java
src/main/java/com/ft/forma/service/WorkoutPlanService.java
src/main/resources/application.properties
src/test/java/com/ft/forma/FormaApplicationTests.java
src/test/java/com/ft/forma/ai/AiRouterTest.java
src/test/java/com/ft/forma/ai/ConversationAndHealthTest.java
src/test/java/com/ft/forma/ai/RoutingAndCapabilityTest.java
src/test/java/com/ft/forma/ai/TestSupport.java
src/test/java/com/ft/forma/ai/VisionRequestTest.java
src/test/java/com/ft/forma/ai/provider/ProviderAdaptersTest.java
src/test/java/com/ft/forma/ai/provider/VisionAdaptersTest.java
src/test/java/com/ft/forma/ai/scheduler/AiJobQueuePolicyTest.java
src/test/java/com/ft/forma/ai/scheduler/FakeTicketStore.java
src/test/java/com/ft/forma/ai/scheduler/ScheduledAiGatewayTest.java
src/test/java/com/ft/forma/logic/FoodAnalysisParserTest.java
src/test/java/com/ft/forma/logic/ImageValidatorTest.java
src/test/java/com/ft/forma/logic/LogicTests.java
src/test/java/com/ft/forma/logic/StructuredOutputParserTest.java
src/test/java/com/ft/forma/security/AdminBootstrapTest.java
src/test/java/com/ft/forma/security/JwtAuthenticationFilterTest.java
src/test/java/com/ft/forma/security/RequestDtosHaveNoPrivilegeFieldsTest.java
src/test/java/com/ft/forma/service/AuthServiceRoleTest.java
src/test/java/com/ft/forma/service/CoachContextTopicsTest.java
src/test/java/com/ft/forma/service/CoachPlansTest.java
src/test/java/com/ft/forma/service/CoachServiceTest.java
src/test/java/com/ft/forma/service/FoodAnalysisServiceTest.java
src/test/java/com/ft/forma/service/GeminiKeyPoolTest.java
src/test/java/com/ft/forma/service/ImageQuotaServiceTest.java
src/test/java/com/ft/forma/service/SchedulerFailureMappingTest.java
vercel.json
```
