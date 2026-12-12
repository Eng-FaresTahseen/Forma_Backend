# MILESTONE_2C2_TO_2C3_HANDOFF.md

## 1. Source state
ZIP `Forma_Backend_Milestone_2C2_Source.zip` = Milestones 1 + 2A + 2B + 2C-1 + 2C-2. Spring Boot 4.0.0, Java 21, base package `com.ft.forma`. **Nothing was compiled or run** (2C-1 and 2C-2 are both unverified). The source is authoritative.
First ask the user (if not done): `mvn -B clean test`, then the 2C-1 and "Milestone 2C-2 additions" sections of `LOCAL_VERIFICATION_CHECKLIST.md`; if compile errors/failures are reported (likely: `UserRepository` native queries, `User.role`, `SecurityConfig`, 2C-1 `AiJob`/`PostgresTicketStore`), fix those first.

## 2. What exists now (do not recreate)
- Roles: `entity/identity/UserRole {USER, ADMIN}`; `users.role` (`User.getRole()`, no setter); migration **`db/migrations/005_user_roles.sql`** (next free number **006**).
- Role per request from the DB: `security/UserRoleResolver` <- `DbUserRoleResolver`; `JwtAuthenticationFilter(JwtService, UserRoleResolver)` sets authority `ROLE_USER`/`ROLE_ADMIN`, principal = user-id `String`. JWT unchanged (no role claim).
- `SecurityConfig`: `/api/admin/**` -> `hasRole("ADMIN")` (anonymous 401, USER 403, existing JSON shapes `{"status","error","message"}`); `UserDetailsService noInMemoryUsers`.
- Bootstrap: `security/AdminBootstrap`, env `FORMA_BOOTSTRAP_ADMIN_USER_ID` (UUID of an existing account; startup only; only while no admin exists).
- `GET /api/admin/me` (`AdminController`, `AdminService`, `AdminDtos.AdminMeResponse{id, publicId, name, email, role, plan}`).
- `GlobalExceptionHandler` maps `AccessDeniedException` -> 403 standard shape.
- Docs: `docs/ROLES_AND_ADMIN.md` (read it first).

## 3. Rules for 2C-3 and later
- Put every new admin route under `/api/admin/**` (automatically ADMIN-only). Do NOT add a second role system or per-route role checks that bypass the URL rule; do not read roles from tokens/headers/bodies.
- Get the caller with `CurrentUser.id()`; an acting admin id for audit trails is that id. Roles can be read with `UserRepository.findRoleNameById`.
- `User` has no role/plan setters. 2C-3 must add its own controlled write path for plan/expiry (there is none today: `subscription_plan` / `subscription_expires_at` are set in SQL) and, if needed, role changes - audited, ADMIN-only, never from a public DTO. Keep `UserPlan` (FREE/PREMIUM) separate from `UserRole`.
- There is no role/plan in `UserDto`/`AuthResponse`; the client learns it is an admin via `GET /api/admin/me`.
- Analytics sources (from the 2C-1 handoff): `ai_usage_event` (long-range, one row per provider attempt), `ai_job` (24 h retention only), `coach_usage`, `image_usage`. Verify real columns before writing queries.
- Error shape for controllers/services: `ResponseStatusException` -> `{"message","errors"...}` via `GlobalExceptionHandler`.

## 4. Contracts / config
No existing route or payload changed. Added: `GET /api/admin/me`. Behaviour: token of a deleted account -> 401; filter DB failure -> 503 JSON. Config added: `FORMA_BOOTSTRAP_ADMIN_USER_ID` (optional).

## 5. Unresolved / known issues
Not compiled; native SQL never executed; real security-chain behaviour untested; `AuthService.ACCESS_DURATION` (reported `expiresIn`, 1 h) vs actual `JWT_EXPIRATION_MS`; `Dockerfile` Java 27 vs pom Java 21; per-instance `RateLimitFilter`/health tracker/key pool; migrations 001-003, `docs/COACH_API.md` and older reports absent from the ZIP; no change-password endpoint; second admin only by SQL until 2C-3.

## 6. Next instructions
Run **only** Milestone 2C-3 (`docs/FORMA_MILESTONE_2C3_PROMPT.md`, identical to the user's file): admin dashboard/analytics/paginated user management and the manual Forma Pro subscription lifecycle. Do not start 2C-4 (support) or 2C-5 (app updates). Keep the no-build/no-run constraint. Update `FORMA_PROJECT_STATE.md`; produce `MILESTONE_2C3_REPORT.md`, `MILESTONE_2C3_TO_2C4_HANDOFF.md`, the complete ZIP, `LOCAL_VERIFICATION_CHECKLIST.md` and the 2C-4 prompt.
