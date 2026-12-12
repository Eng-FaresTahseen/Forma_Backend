# MILESTONE_2C4B_TO_2C5_HANDOFF.md

## 1. Source state
`Forma_Backend_Milestone_2C4B_Source.zip` = M1 + 2A + 2B + 2C-1 + 2C-2 + 2C-3 + 2C-4A + **2C-4B**. Spring Boot 4.0.0, Java 21, package `com.ft.forma`. **Nothing compiled or run since Milestone 1.** Next migration number: **009** (008 = FAQ + redemption codes).
Before new work ask the user (if not done) for: `mvn -B clean test`; run `db/migrations/006`, `007`, `008` locally (twice each); the 2C-3, 2C-4A and 2C-4B sections of `LOCAL_VERIFICATION_CHECKLIST.md` (especially 2C-4B items 2, 16, 17, 19); fix reported compile/startup errors first (suspects: `MILESTONE_2C4B_REPORT.md` §6).

## 2. Scope confirmation
Done: FAQ and one-time Forma Pro redemption codes (docs: `docs/FAQ_AND_REDEMPTION_API.md`). **2C-5 (GitHub Releases application updates) has NOT been started.** `FORMA_MILESTONE_2C5_PROMPT.md` is referenced by the ledger but was **not in the supplied ZIP**; no 2C-5 prompt was created. The user supplies it. The consolidated Flutter API guide is deferred until all backend milestones are done.

## 3. What exists (do not recreate)
- FAQ: `/api/faq` (users, active only), `/api/admin/faq` (+`/{id}`, `PUT`, `PATCH /{id}/active`); table `faq_entry`.
- Codes: `/api/admin/redemption-codes` (create/list/get/revoke), `/api/redemption-codes/redeem`; table `pro_redemption_code`; code hash helper `service/RedemptionCodes`; audit action `CODE_REDEEMED`.
- Reusable conventions confirmed again: admin routes under `/api/admin/**` need no `SecurityConfig` change; identity from `CurrentUser.id()`; DB-role re-check in admin services; `PageOf<T>`; `SupportService.pageable/toPage` and `SupportText.clean` (package-private, `com.ft.forma.service`); `UserRepository.lockById`; plan writes only through `SubscriptionService` → `User.grantPremium`; indexes/FKs/CHECKs only in migrations (idempotent `IF NOT EXISTS` + `DO $$`); register every new `@RequestBody` type in `RequestDtosHaveNoPrivilegeFieldsTest`.
- `RateLimitFilter`: `RULES` is `Map.ofEntries` (9 rules, no 10-entry limit anymore) plus `IP_RULES`. A 2C-5 public update-check endpoint, if it is unauthenticated, needs an explicit `permitAll` rule in `SecurityConfig` **and** a per-IP rate-limit rule (the filter keys rules by exact POST path today: it only applies rules to `POST`; a `GET` limiter would need a small filter change).
- Environment: no new variables in 2C-4B. `.env.example` already lists the reserved 2C-5 names `GITHUB_RELEASE_OWNER`, `GITHUB_RELEASE_REPO`, `GITHUB_RELEASE_ASSET_NAME`.

## 4. Open items worth knowing
- No user-facing read route for the user's own plan/expiry was found (admin `GET /api/admin/users/{id}` and `/api/admin/me` expose it; Coach limits use it). Redeem's response is the only user-visible confirmation. Consider adding one in a later milestone and describing it in the Flutter guide.
- Carried over (unchanged): not compiled/run; analytics, support and redemption SQL untested; Dockerfile Java 27 vs pom 21; per-instance `RateLimitFilter`, `ProviderHealthTracker`, `GeminiKeyPool`; no notification of subscription decisions or support replies (Flutter polls); no role-management endpoint; `ACCESS_DURATION` vs `JWT_EXPIRATION_MS`; JSON body size not capped at servlet level.

## 5. Next
Run only Milestone 2C-5 with the user's prompt. Keep the no-build/no-run rule if the user repeats it, and produce the usual report/state/handoff/ZIP/checklist update. Do not rebuild FAQ or redemption codes.
