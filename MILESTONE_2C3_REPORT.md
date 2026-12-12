# MILESTONE_2C3_REPORT.md

## Verification status
**Build, tests, SQL execution and runtime: `NOT RUN - explicitly skipped at the user's request`.** Nothing was compiled, no test executed, no database/provider/Git contacted. All statements below are from static review. Contract details: `docs/ADMIN_API.md`; manual scenarios: `LOCAL_VERIFICATION_CHECKLIST.md` ("Milestone 2C-3 additions").

## Inspection summary (bounded)
Read: 2C-2 handoff, `User`/`UserPlan`/`UserRole`, `UserRepository`, `SecurityConfig`, `GlobalExceptionHandler`, `ErrorResponse`, `AdminController/Service/Dtos`, `CurrentUser`, `AiUsageEvent` (+repo), `CoachUsage`, `ImageUsage`, `ImageQuotaService`, profile/signup DTO checks, `application.properties` (jpa), the 2C-2 docs/tests used as conventions.
Answers: (1) plan/expiry = `users.subscription_plan` (String, "PREMIUM" or null) + `subscription_expires_at`; `getEffectivePlan()` exists; role enum `UserRole`; principal = user-id String; `/api/admin/**` = `hasRole("ADMIN")`. (2) controllers return records / `ResponseEntity`, errors via `ResponseStatusException` -> `ErrorResponse`. (3) `ai_usage_event` (per provider attempt: user_id, plan, feature, provider, model, capability TEXT|VISION, success, failure_kind, tokens, latency_ms, created_at), `coach_usage`, `image_usage`; `users.created_at`. (4) migrations in `db/migrations`, last = 005 -> **006**; Hibernate `ddl-auto=update` also active. (5) No audit/subscription-request facility existed -> new tables. (6) No request DTO carries plan/role/expiry; `User` has no setters; `RequestDtosHaveNoPrivilegeFieldsTest` guards it. No blocker: the 2C-2 foundation is sound.

## Implemented
- **A. Dashboard/analytics/users** (read-only, DB-side aggregates, `FILTER` clauses, no entity loading): summary, AI analytics with filters + breakdowns + daily series, registrations by day/week/month, paginated/filterable/sortable user list (page size <=100, whitelisted sort, escaped `LIKE` search), user detail (+ last 10 subscription audit rows), per-user usage.
- **B. Manual Forma Pro**: persisted requests (PENDING/APPROVED/REJECTED/CANCELLED), user submit/list/get/cancel (ownership from the token, 404 for others' ids), admin list/get/approve/reject, admin ACTIVATE/EXTEND/DEACTIVATE, append-only audit.
- **Integrity**: row locks (`lockById`, `findByIdForUpdate`), single transaction per decision, 409 on repeats/conflicts, partial unique index for one PENDING per user (+ service check under the user lock), admin cannot decide own request, expiry validation (future, <= ~5 years, exactly one of date/duration), no shortening on approve/EXTEND, deactivation clears plan+expiry.
- **Privilege escalation**: re-verified; plan can only change in `SubscriptionService` via `User.grantPremium/revokePremium`; new user-facing body `CreateRequest` has only `message` and is registered in the mass-assignment test.

## Files
Created: `entity/subscription/{SubscriptionRequest,SubscriptionRequestStatus,SubscriptionAudit}.java`; `repository/subscription/{SubscriptionRequestRepository,SubscriptionAuditRepository}.java`; `repository/admin/AdminQueryRepository.java`; `dto/{SubscriptionDtos,AdminAnalyticsDtos}.java`; `service/{AdminAnalyticsService,SubscriptionService}.java`; `controller/{AdminDashboardController,AdminUserController,AdminSubscriptionRequestController,SubscriptionRequestController}.java`; `db/migrations/006_admin_subscriptions.sql`; `docs/ADMIN_API.md`; tests `service/SubscriptionServiceTest`, `service/AdminAnalyticsServiceTest`, `repository/admin/AdminQueryRepositoryTest`; `MILESTONE_2C3_REPORT.md`, `MILESTONE_2C3_TO_2C4_HANDOFF.md`, `FORMA_MILESTONE_2C4_PROMPT.md`.
Modified: `entity/identity/User.java` (4 methods), `repository/identity/UserRepository.java` (`lockById`), `RequestDtosHaveNoPrivilegeFieldsTest` (one list entry), `FORMA_PROJECT_STATE.md`, `LOCAL_VERIFICATION_CHECKLIST.md`. No change to `SecurityConfig`, `application.properties`, `pom.xml`, `.env.example` (no new configuration).

## Architecture decisions
- Plain SQL via `NamedParameterJdbcTemplate` for analytics/listing (optional filters, `FILTER`, `date_trunc`); only whitelisted fragments are concatenated, all values bound. `OffsetDateTime` is bound for timestamps (pgjdbc does not accept `Instant`).
- User rows for lists/requesters are read by SQL projection, not `User` entities, because `User` has eager one-to-ones that would cause N+1.
- User row lock is an id-only native query: locking the entity could join eager relations and PostgreSQL rejects `FOR UPDATE` on outer joins.
- Request-row-then-user-row lock order everywhere; direct changes lock only the user -> no lock cycle.
- Deactivation clears the stored plan (matches the "PREMIUM or empty" convention); history is in `subscription_audit`.
- Rejection/cancel write no audit row (no plan change); the decision fields on the request are the record.
- Repeated decisions return 409 rather than silently succeeding.

## Risks / limitations
- Never compiled; likely spots: nested-record imports, native `Optional<UUID>` return, `NamedParameterJdbcTemplate` availability on Spring Boot 4 (expected via `spring-boot-starter-data-jpa`; if the bean is missing add `spring-boot-starter-jdbc` to `pom.xml`), Jackson 3 `Instant` binding in bodies.
- SQL (`FILTER`, `date_trunc`, `ESCAPE '\'`, `GROUP BY alias`) never executed.
- The partial unique index exists only after running migration 006.
- Metrics unavailable by design: Forma rate-limit hits, quota rejections, true operation counts, account status (see `docs/ADMIN_API.md`).
- `usage_date` totals depend on `coach.quota-timezone`; analytics days are UTC.
- Analytics queries scan `ai_usage_event` by `created_at` index; very large tables with 1-year ranges may be slow (no rollup tables added).
- No user-facing endpoint reports the user's own plan/expiry (outside scope); no notification to users on decision (they poll their requests).
- No endpoint to change roles (not requested); second admin still by SQL.
- Pre-existing: Dockerfile Java 27 vs pom Java 21, per-instance `RateLimitFilter`, `ACCESS_DURATION` mismatch.

## Archive contents
See the final listing in the chat message (generated from the ZIP itself). The ZIP is complete (pom, Dockerfiles, vercel.json, migrations, docs, `.env.example`, tests); it contains no `.env`, `.git`, `target`, or secrets.
