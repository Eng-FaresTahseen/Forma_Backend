# MILESTONE_2C4B_REPORT.md — FAQ + one-time Forma Pro redemption codes

**Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.**
Nothing was compiled, no test was executed, migration 008 was never run, the app was never started, nothing was committed/pushed/deployed. Verification done: reading the source named in the prompt, plus a brace/parenthesis/unused-import script over every new or changed Java file.

## 1. Scope
Implemented 2C-4B only: FAQ and one-time Forma Pro redemption codes. The 2C-4A support system was not touched. 2C-5, payments, Flutter UI and the consolidated Flutter API guide were not started.
Inspected (bounded): ZIP listing, `FORMA_PROJECT_STATE.md`, `MILESTONE_2C4A_TO_2C4B_HANDOFF.md`, `docs/ADMIN_API.md`/`SUPPORT_API.md`, `CurrentUser`, `SecurityConfig` (admin rule line), `RateLimitFilter`, `User`, `SubscriptionService`, `SubscriptionAudit` + repository, `UserRepository`, `SupportService`/`AdminSupportService`/`SupportText` helpers, `GlobalExceptionHandler` head, migrations 006/007, `RequestDtosHaveNoPrivilegeFieldsTest`, `SubscriptionServiceTest` style.

## 2. Files
**New (main):** `entity/faq/{FaqEntry,FaqCategory}`, `entity/subscription/{RedemptionCode,RedemptionCodeStatus}`, `repository/faq/FaqEntryRepository`, `repository/subscription/RedemptionCodeRepository`, `dto/{FaqDtos,RedemptionCodeDtos}`, `service/{FaqService,RedemptionCodeService,RedemptionCodes}`, `controller/{FaqController,AdminFaqController,RedemptionCodeController,AdminRedemptionCodeController}`.
**Changed (main):** `SubscriptionAudit` (+`CODE_REDEEMED`), `SubscriptionService` (+`CodeGrant`, `grantFromCode`; nothing existing altered), `RateLimitFilter` (see §5).
**New (db):** `db/migrations/008_faq_and_redemption_codes.sql` (latest before it verified = 007).
**New (tests, not run):** `RedemptionCodesTest` (7), `RedemptionCodeServiceTest` (19), `FaqServiceTest` (10); `RequestDtosHaveNoPrivilegeFieldsTest` extended with 5 DTOs. Static `@Test` count 249 → 285.
**Docs:** new `docs/FAQ_AND_REDEMPTION_API.md`; cross-reference in `docs/ADMIN_API.md`; `docs/FORMA_MILESTONE_2C4B_PROMPT_COMPACT.md` (prompt copy); `FORMA_PROJECT_STATE.md`, `LOCAL_VERIFICATION_CHECKLIST.md` updated; `MILESTONE_2C4B_TO_2C5_HANDOFF.md` new. `.env.example`, `SecurityConfig`, `application.properties`, Dockerfiles, `vercel.json`, `pom.xml`: unchanged.

## 3. API contracts (exact; full JSON in `docs/FAQ_AND_REDEMPTION_API.md`)
| Method + path | Role | Result |
|---|---|---|
| `GET /api/faq?category&page&size` | any signed-in user | active entries only (default size 100, max 200) |
| `GET /api/admin/faq?active&category&page&size` | ADMIN | all entries |
| `GET /api/admin/faq/{id}` | ADMIN | one entry |
| `POST /api/admin/faq` | ADMIN | 201 |
| `PUT /api/admin/faq/{id}` | ADMIN | replace question/answer/category/displayOrder |
| `PATCH /api/admin/faq/{id}/active` `{"active":bool}` | ADMIN | activate/deactivate |
| `POST /api/admin/redemption-codes` `{durationDays, redeemBefore?, label?}` | ADMIN | 201, raw `code` **once**, `no-store` |
| `GET /api/admin/redemption-codes?status&page&size` | ADMIN | status = ACTIVE/EXPIRED/REDEEMED/REVOKED |
| `GET /api/admin/redemption-codes/{id}` | ADMIN | safe metadata |
| `POST /api/admin/redemption-codes/{id}/revoke` | ADMIN | unused code only (409 otherwise) |
| `POST /api/redemption-codes/redeem` `{"code":"…"}` | any signed-in user | `{plan, expiresAt, grantedDays, extended}` |

User read route chosen as `/api/faq` (flat resource under `/api`, like `/api/support`, `/api/subscription-requests`). FAQ visibility: users only see `active = true`; no user route returns an inactive entry.

## 4. Key design decisions
- **FAQ:** fixed category enum (stable client keys); plain text with the existing `SupportText.clean` rules (blank/NUL rejected, nothing escaped); nothing seeded; explicit finder methods instead of one "optional-filter" JPQL query (null-parameter typing on PostgreSQL could not be checked without running anything); `PUT` replaces content, `PATCH …/active` toggles visibility and is idempotent; last write wins on concurrent edits (documented).
- **Code format:** 16 Crockford base32 characters (80 bits) from `SecureRandom`, shown as `FORMA-XXXX-XXXX-XXXX-XXXX` (longer than the prompt's example on purpose, to make guessing infeasible). Normalisation documented (case, hyphens/whitespace, optional `FORMA`, O/I/L look-alikes).
- **Hash:** SHA-256 of `"forma-pro-code-v1:" + canonical`. No pepper: the input is random, not a password, so no new secret/env var was introduced. Trade-off: a database leak exposes hashes of 80-bit codes (not practically invertible); a pepper would add a mandatory secret and key-rotation duty. The entity has **no getter for the hash**; no DTO has a hash field; a test asserts both.
- **Raw code exposure:** only in the create response (`Cache-Control: no-store`). The create route deliberately does **not** use `Idempotency-Key`, because `IdempotencyService` persists the response body (it would store the raw code).
- **Expiry:** `redeemBefore` persisted, EXPIRED derived at read time (no scheduler, no stale state). Admin filter implemented with two JPQL queries.
- **Auditing:** the existing facility is reused. `subscription_audit.action` had a DB CHECK (006) → new action `CODE_REDEEMED`, migration 008 drops/recreates `ck_subaudit_action` (old migration untouched), and drops a Hibernate-created `subscription_audit_action_check` if one exists (a real risk with `ddl-auto=update`). Actor = the redeeming user; note carries the code **id** only.
- **Plan write path:** `SubscriptionService.grantFromCode` (propagation MANDATORY) → `User.grantPremium`; no second subscription system, no other writer of the user's plan.

## 5. Security and concurrency
- All admin routes: `/api/admin/**` → `hasRole("ADMIN")` (existing rule) **plus** a DB role re-check in each service method. User routes: default `authenticated()`. No `SecurityConfig` change was needed.
- Redeem identity: `CurrentUser.id()` only; `RedeemRequest` contains only `code`; `@JsonIgnoreProperties(ignoreUnknown=true)`; all 5 new request DTOs registered in the mass-assignment guard test.
- **One transaction** (`redeem`): user row lock → `SELECT … FOR UPDATE` on the code (by hash) → checks → `grantFromCode` (audit + plan) → mark REDEEMED. Exceptions roll back all three. Same code, two users: the loser blocks on the code row, re-reads `REDEEMED`, gets the generic 400, no plan/audit change. Lock order user → code everywhere (revoke locks only the code) → no deadlock cycle. DB backing: `uk_redcode_hash` UNIQUE and `ck_redcode_state` (REDEEMED ⇒ `redeemed_at`).
- Same user, many different codes in parallel: serialised by the user lock; expiries accumulate.
- Error uniformity: unknown / malformed / used / revoked / past-deadline → identical 400 and message. Deliberate 409s (active Pro without end date; >~5 years) leak validity only to someone who already holds a valid code, and the code is **not consumed**.
- **Rate limits:** redeem 5/min per user (new `Rule`) and 20/min per IP (new `IP_RULES` map applied on top of the user rule). `RULES` converted from `Map.of` (limit 10 entries) to `Map.ofEntries` (now 9). The filter's counting logic was extracted into a private `hit(...)` method; behaviour of existing rules is meant to be identical (retry-after is the max over applicable windows). Still per instance.
- No raw code or hash is logged anywhere (no logging statements were added to these classes).

## 6. Risks / not verified
1. **Nothing compiled or run.** Compile suspects: `RateLimitFilter` refactor; `Propagation` import in `SubscriptionService`; the JPQL in `RedemptionCodeRepository`; tests using Mockito `any()` on generic `save`.
2. Row-lock behaviour, rollback of audit+plan, migration 008 (esp. the `DO $$` block recreating the CHECK), constraint names, JSON binding, rate-limit window logic, `no-store` header: unverified (checklist items 2, 16, 17, 19).
3. If `subscription_audit` (or the new tables) are created by Hibernate before migration 008 runs, run the script **before** the first redemption; the script handles the Hibernate-made audit CHECK.
4. `RateLimitFilter` per-user fallback: if no principal is present the user rule keys by IP (same as before); that key also collides with the IP-rule window (only for unauthenticated calls, which are 401 anyway).
5. No user-facing "my plan/expiry" read route was found in the inspected files: after a network failure a client cannot confirm whether a redeem succeeded (a retry answers the generic 400). Candidate for a later milestone / the Flutter guide.
6. No bulk creation, export, usage reporting, or code-by-code lookup by raw code for admins (by design: the hash is one-way).
7. Carried over from earlier milestones (unchanged): nothing compiled since Milestone 1, Dockerfile Java 27 vs pom 21, per-instance `RateLimitFilter`/`ProviderHealthTracker`/`GeminiKeyPool`, no user notifications, no role-management endpoint, `ACCESS_DURATION` vs `JWT_EXPIRATION_MS`, JSON body size not capped at servlet level.

## 7. Verification status
**Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.** Local scenarios (FAQ, valid/invalid/replayed/expired/revoked codes, Pro extension, concurrent redemption, atomic rollback, authorization) are in `LOCAL_VERIFICATION_CHECKLIST.md` → "Milestone 2C-4B additions" (21 items).
