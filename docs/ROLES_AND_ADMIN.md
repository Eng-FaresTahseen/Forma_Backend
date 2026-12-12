# Roles, first-admin bootstrap and admin authorization (Milestone 2C-2)

Status: implemented, **not compiled, not run** (`NOT RUN - explicitly skipped at the user's request`).

## 1. Roles
- Exactly two application roles: `USER` and `ADMIN` (`entity/identity/UserRole`). Spring authorities: `ROLE_USER`, `ROLE_ADMIN`.
- Stored in `users.role` (`varchar(16) NOT NULL DEFAULT 'USER'`, CHECK in `('USER','ADMIN')`). Migration: `db/migrations/005_user_roles.sql`
  (idempotent; every existing account becomes `USER`; nobody becomes `ADMIN` by migration). Hibernate `ddl-auto=update` can add the same column.
- **Role is not plan.** `subscription_plan` / `getEffectivePlan()` (`FREE` / `PREMIUM`) is unchanged and independent. A Premium user is not an admin; an admin is FREE unless given a plan.
- No role in `UserDto`, `AuthResponse` or any existing response (no contract change). An admin client asks `GET /api/admin/me` (200 = admin, 403 = not admin).

## 2. How the role reaches a request (decision: database lookup per request)
`JwtAuthenticationFilter` validates the token, takes the **subject** (user id) and reads the role from `users.role` with one primary-key query
(`DbUserRoleResolver` -> `UserRepository.findRoleNameById`, no entity loaded). The role is **never** read from the token, a header, a query parameter or a body.

| | Role in DB (chosen) | Role as JWT claim (rejected) |
|---|---|---|
| Demotion / promotion | effective on the very next request | only after the token expires (up to the access lifetime, 1 h) unless extra revocation state is added |
| Old tokens (no claim) | work; get the account's current role | need a "missing claim = USER" rule plus a re-login to ever become ADMIN |
| Cost | +1 indexed read per authenticated request | none |
| Forgery risk | none (token only proves identity) | depends on signing-key secrecy for privilege |
| Deleted account | token no longer authenticates (401) | token keeps working until expiry |

Consequences:
- `JwtService` and token format are **unchanged**. Tokens issued before 2C-2 keep working and are treated as whatever role the account has now (`USER` for everyone until a first admin is provisioned). A token can never carry or imply `ADMIN`.
- Login, refresh, logout and `/api/auth/me` contracts are unchanged (refresh rotation/reuse detection untouched).
- Behaviour change (safe): a valid token whose account was deleted used to authenticate and then fail later; it is now a plain **401**.
- If the database cannot be read during the lookup the filter answers **503** JSON `{"status":503,"error":"SERVICE_UNAVAILABLE","message":"The server had a problem. Please try again."}` (not 401, so the app does not log the user out because of an outage).
- `RateLimitFilter` / `CurrentUser` still see the principal as the user id `String` (unchanged).

## 3. Authorization rule
`SecurityConfig`: `requestMatchers("/api/admin/**").hasRole("ADMIN")`, evaluated before the public routes and `anyRequest().authenticated()`.

| Caller | Result | Body (existing shapes, unchanged) |
|---|---|---|
| no / invalid / expired token | **401** | `{"status":401,"error":"UNAUTHORIZED","message":"Please log in again."}` |
| valid token, role USER | **403** | `{"status":403,"error":"FORBIDDEN","message":"You are not allowed to do that."}` |
| valid token, role ADMIN | handler runs | |
| valid token, account deleted | **401** | as above |

Public routes are exactly as before: `POST /api/auth/{signup,login,logout,refresh}` and `GET /`. CSRF stays disabled, sessions stay `STATELESS`, `RateLimitFilter` still runs after the JWT filter, `formLogin`/`httpBasic` stay disabled.
Spring Boot's default in-memory user (generated password printed in the log) is switched off by declaring a `UserDetailsService` bean that never returns a user (`SecurityConfig.noInMemoryUsers`).
`GlobalExceptionHandler` also maps `AccessDeniedException` thrown inside a controller to a 403 in the standard error shape (it used to fall into the generic 500; nothing throws it today).

## 4. Endpoint added
`GET /api/admin/me` (ADMIN only) -> `200 {"id","publicId","name","email","role":"ADMIN","plan":"FREE|PREMIUM"}`. Own data only; no password hash, tokens or metrics.

## 5. Signup and mass assignment
- `POST /api/auth/signup` always creates a `USER` (entity default; `User` has **no role setter**). `SignupRequest` carries `@JsonIgnoreProperties(ignoreUnknown = true)`: a client-sent `role`, `admin`, `subscriptionPlan` ... is **ignored** (deterministically, whatever the global Jackson setting), never rejected and never bound.
- Audit of every `@RequestBody` type (signup, login, refresh, logout, onboarding, chat, conversations, groups, nutrition, weight, workout): all are DTOs, none has a role/plan/subscription property; no entity is bound from a request. The only profile write path is `POST /api/profile/onboarding` (`OnboardingRequest` record, fixed fields). `RequestDtosHaveNoPrivilegeFieldsTest` guards this (add new request types to its list).
- There is no endpoint that changes a role. Promotion happens only through section 6 or SQL.

## 6. Provisioning the first ADMIN
Variable: **`FORMA_BOOTSTRAP_ADMIN_USER_ID`** (property `forma.bootstrap-admin.user-id`). Empty/unset = feature off (default). Value = the **UUID of an existing account**
(the `user.id` field of the signup/login response, or `select id from users where email = '...'`).

Why a user id and not an email: ids are generated by the server and cannot be chosen by a client, so nobody can sign up as the "admin email" and be promoted at the next restart.

Behaviour (`security/AdminBootstrap`, runs once per application start):
1. empty -> nothing. Not a UUID -> warning, nothing changed.
2. If **any** administrator already exists -> ignored (this is the "one-time" rule: a restart can never re-promote an account that was demoted).
3. If the id matches no account -> warning; **an account is never created**.
4. Otherwise one atomic SQL statement promotes that account only while no admin exists (two instances starting together are safe; the second changes 0 rows).
5. It never throws: a failure is logged (exception class only) and the app starts normally. The id is never logged.

Steps: (1) create the account in the app (normal signup). (2) Take its `id`. (3) Set `FORMA_BOOTSTRAP_ADMIN_USER_ID=<uuid>` in the environment (Vercel: Project Settings > Environment Variables; local: `.env`) and redeploy/restart. (4) Log in again and call `GET /api/admin/me` -> 200. (5) **Remove the variable** and redeploy (it is harmless afterwards but should not stay).
Alternative without any variable (explicit one-off SQL, same effect): `UPDATE users SET role = 'ADMIN' WHERE id = '<uuid>';`. Use SQL also to add a *second* admin (the variable only works while there is no admin); in-app user management is 2C-3 scope. Demotion: `UPDATE users SET role = 'USER' WHERE id = '<uuid>';` (effective on the next request).

Credentials: the bootstrap value is not a secret or a credential (cannot authenticate anyone). To rotate/cut an admin's access: demote with SQL (immediate), revoke refresh tokens with
`UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = '<uuid>' AND revoked_at IS NULL;`, and/or change `JWT_SECRET` (invalidates **all** access tokens; users re-obtain them through refresh). There is no change-password endpoint in the code base (not added here).

## 7. Known limits
- Never compiled/run: native queries (`existsByRole`, `findRoleNameById`, `promoteToAdminIfNoAdmin`), the `users.role` column mapping with `columnDefinition`, and the filter chain order need the local checklist.
- +1 DB read per authenticated request (by design). No cache, so revocation is immediate; if load ever matters, add a very short cache knowingly.
- Plan changes still have no write path in the code (they are made in the database); that is 2C-3.
