# MILESTONE_2C4A_TO_2C4B_HANDOFF.md

## 1. Source state
`Forma_Backend_Milestone_2C4A_Source.zip` = M1 + 2A + 2B + 2C-1 + 2C-2 + 2C-3 + **2C-4A**. Spring Boot 4.0.0, Java 21, package `com.ft.forma`. **Nothing compiled or run since Milestone 1.** Next migration number: **008** (007 = support tickets).
Ask the user first (if not done): `mvn -B clean test`, run `db/migrations/006_…sql` and `007_support_tickets.sql` locally, then the 2C-3 and 2C-4A sections of `LOCAL_VERIFICATION_CHECKLIST.md`; fix reported compile/startup errors before new work (suspects: `MILESTONE_2C4A_REPORT.md` §7).

## 2. Confirmation of scope
**FAQ and Forma Pro redemption codes have NOT been implemented** (no table, entity, route, DTO or doc). 2C-5 (application updates) has not been started. `FORMA_MILESTONE_2C4_PROMPT.md` (written in 2C-3, still in the ZIP root) describes the combined 2C-4 scope; its support-ticket parts are now done by 2C-4A, so for 2C-4B use only its FAQ and redemption-code parts (or the user's dedicated 2C-4B prompt, if they have one). No 2C-4B prompt was generated.

## 3. What exists (do not recreate)
- Support (2C-4A): see `FORMA_PROJECT_STATE.md` "Milestone 2C-4A state" and `docs/SUPPORT_API.md`. Routes `/api/support/**` and `/api/admin/support/**`; tables `support_ticket`, `support_message`, `support_internal_note`, `support_event`.
- Conventions 2C-4B should follow (all already used by 2C-3/2C-4A):
  - Admin routes under `/api/admin/**` (ADMIN-only rule in `SecurityConfig`; nothing to add for `/api/admin/faq/**` or `/api/admin/redemption-codes/**`). User/authenticated routes need no `SecurityConfig` change either (`anyRequest().authenticated()`). **Everything except signup/login/logout/refresh and `GET /` already requires a token** — a "public FAQ" would need an explicit `permitAll` rule; the prompt asks for authenticated read, so none is needed.
  - Identity from `CurrentUser.id()`; services re-check the DB role for admin operations (`AdminSupportService.requireAdmin` pattern; `UserRepository.findRoleNameById`).
  - Pagination: `SubscriptionDtos.PageOf<T>` (`items,page,size,totalItems,totalPages`), 0-based page ≤100000, caps 50/100, stable order with `id` tie-breaker; helpers `SupportService.pageable/toPage` (package-private) or `AdminAnalyticsService.bad(...)` for 400s.
  - Errors via `ResponseStatusException`; standard `ErrorResponse`; other users' resources = 404.
  - Locking: `UserRepository.lockById` (native, id-only) then load; JPQL `PESSIMISTIC_WRITE` `findByIdForUpdate` for row locks.
  - Idempotency: `Idempotency-Key` header + `IdempotencyService.once(User, key, "METHOD /path", Type.class, supplier)` (call it inside a transaction that already holds the locks you need).
  - Text rules: `SupportText.clean` (package-private, trims, bounds, rejects control chars; plain text, no HTML).
  - Entities: plain UUID columns, `@GeneratedValue(strategy = GenerationType.UUID)`, no `@Index` annotations; **indexes/FKs/CHECKs only in the migration script** (idempotent `IF NOT EXISTS` + `DO $$` format of 006/007).
  - Guard test: register every new `@RequestBody` type in `RequestDtosHaveNoPrivilegeFieldsTest` (forbidden property names: role(s), admin, authority, plan, subscription*, premium, userid…). A redemption request body must therefore not be named like those (e.g. use `code` only).
  - Rate limiting: `RateLimitFilter.RULES` (`Map.of`, now **8 of max 10** entries — switch to `Map.ofEntries` if more rules are added). A redeem endpoint needs a strict per-user rule (brute-force protection) and ideally per-IP.
- Plan/expiry writes: **only** `SubscriptionService` → `User.grantPremium(Instant)` / `revokePremium()`. A redemption flow must reuse that path (user-row lock, expiry rules `validFuture`/MAX 5 years, effective-plan semantics) rather than write the user entity elsewhere. Note `SubscriptionService.applyGrant/audit` are private and `subscription_audit.action` has a **DB CHECK** (`ck_subaudit_action IN ('REQUEST_APPROVED','ACTIVATE','EXTEND','DEACTIVATE')`, migration 006, plus Java `SubscriptionAudit.Action`): auditing a code redemption there needs a NEW migration that drops/recreates that constraint with the extra value (never edit 006), or a separate redemption table that records user/code/time. Decide and document; do not insert support events into `subscription_audit`.
- No existing FAQ-like or code-like table/class exists in the source (verified by inspection of the file list). `SupportCategory` is a support-only enum; FAQ categories should be their own fixed set.

## 4. Configuration
No new environment variables in 2C-4A; `.env.example` unchanged.

## 5. Unresolved (carried over)
Not compiled/run; analytics/support SQL untested; Dockerfile Java 27 vs pom 21; `RateLimitFilter`, `ProviderHealthTracker`, `GeminiKeyPool` per instance; no user notification of subscription decisions or support replies (Flutter polls); no role-management endpoint; `ACCESS_DURATION` vs `JWT_EXPIRATION_MS`; JSON body size not capped at servlet level.

## 6. Next
Run only Milestone 2C-4B (FAQ + redemption codes). Do not start 2C-5. Keep the no-build/no-run constraint, produce the usual report/state/handoff/ZIP/checklist update. Do not generate another 2C-4B prompt if the user already supplies one.
