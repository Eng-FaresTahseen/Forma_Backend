# MILESTONE_2C3_TO_2C4_HANDOFF.md

## 1. Source state
`Forma_Backend_Milestone_2C3_Source.zip` = M1 + 2A + 2B + 2C-1 + 2C-2 + 2C-3. Spring Boot 4.0.0, Java 21, package `com.ft.forma`. **Nothing compiled or run since Milestone 1** (2A..2C-3 unverified). Next migration number: **007**.
First ask the user (if not done): `mvn -B clean test`, run `db/migrations/006_admin_subscriptions.sql` locally, then the 2C-1/2C-2/2C-3 sections of `LOCAL_VERIFICATION_CHECKLIST.md`; fix reported compile/startup errors first (suspects listed in `MILESTONE_2C3_REPORT.md`).

## 2. What exists (do not recreate)
- Roles/security (2C-2): `UserRole`, DB-loaded role per request, `/api/admin/**` = ADMIN. `CurrentUser.id()` is the caller (acting admin id).
- 2C-3 classes: see `FORMA_PROJECT_STATE.md` ("Milestone 2C-3 state"). Routes: `GET /api/admin/{dashboard/summary, analytics/ai, analytics/registrations, users, users/{id}, users/{id}/usage}`, `PUT /api/admin/users/{id}/subscription`, `GET /api/admin/subscription-requests[/{id}]`, `POST /api/admin/subscription-requests/{id}/{approve|reject}`, `POST|GET /api/subscription-requests`, `GET /api/subscription-requests/{id}`, `POST /api/subscription-requests/{id}/cancel`. Contract: `docs/ADMIN_API.md`.
- Reusable pieces for 2C-4: `AdminQueryRepository.users(Collection<UUID>)` (batch safe user identity, avoids `User` entity N+1), `SubscriptionDtos.PageOf<T>`, `PageRequest` conventions (max size, 404-not-403 for others' resources), row-lock pattern (`findByIdForUpdate` JPQL, native `lockById`), `SubscriptionService.cleanText`.
- Write path for plan/expiry: only `SubscriptionService` -> `User.grantPremium/revokePremium`; audit table `subscription_audit`. Role changes still SQL-only.

## 3. Rules that still hold
New admin routes go under `/api/admin/**`; user routes use `CurrentUser.id()` (never a client user id); responses use dedicated DTOs; errors via `ResponseStatusException`; do not add a second role system; do not add fields named role/plan/subscription/userId to any user request body (guard test `RequestDtosHaveNoPrivilegeFieldsTest` — add new `@RequestBody` types to its list).

## 4. Configuration
No new environment variables in 2C-3. `.env.example` unchanged.

## 5. Unresolved
Not compiled/run; analytics SQL untested; partial unique index only via migration 006; Dockerfile Java 27 vs pom 21; `RateLimitFilter` and health tracker per instance; no way to see own plan via a user endpoint; no user notification on decisions; no role-management endpoint; `ACCESS_DURATION` vs `JWT_EXPIRATION_MS`.

## 6. Next
Run only Milestone 2C-4 from `FORMA_MILESTONE_2C4_PROMPT.md` (support tickets / client-admin messaging). Do not start 2C-5. Keep the no-build/no-run constraint, produce the usual report/state/handoff/ZIP/checklist, and write `FORMA_MILESTONE_2C5_PROMPT.md` only if it is not already supplied.
