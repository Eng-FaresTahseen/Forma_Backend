# FORMA BACKEND — MILESTONE 2C-4B
## FAQ + One-Time Forma Pro Redemption Codes

You are continuing the existing Forma Spring Boot backend in a fresh conversation. The user attaches **one complete source ZIP produced after Milestone 2C-4A** and this prompt. The ZIP is the source of truth; do not rely on previous chats.

## 1. Strict scope and token-saving rules

Implement **2C-4B only**:
- FAQ read/admin management.
- One-time Forma Pro redemption codes.

Do not modify or rebuild the 2C-4A support system unless a direct dependency requires a small compatibility fix. Do not start 2C-5, implement Flutter UI, payments, or unrelated refactoring.

To save tokens, inspect only:
- ZIP file listing;
- `FORMA_PROJECT_STATE.md` and the 2C-4A handoff/report if present;
- relevant API docs;
- security/current-user conventions;
- `User`, subscription service/audit/repositories/DTOs;
- latest migration and migration conventions;
- the mass-assignment guard test.

Do not scan or explain the whole project. Reuse existing code and conventions; do not create a second subscription system.

**Execution restrictions:** Do not run Maven/Gradle, tests, builds, Docker, dependency installs, benchmarks, or live API/database/provider/GitHub calls. Do not commit, push, merge, or deploy. Do not inspect or change secrets or Vercel settings. You may add focused test source files but must not execute them. State in every report: **NOT RUN — explicitly skipped at the user's request.**

## 2. FAQ

Implement a small FAQ feature:

- Authenticated users can list **active** FAQ entries only.
- ADMIN can create, list all (active and inactive), get by ID, update, and activate/deactivate entries under `/api/admin/faq`.
- Store question, answer, category, display order, active status, and timestamps as appropriate.
- Validate required fields and sensible length limits. Use plain text; do not introduce unsafe HTML rendering.
- Do not seed invented/sensitive FAQ content.

Choose the user read route consistent with the existing API conventions and document the exact path.

## 3. One-time Forma Pro redemption codes

### Admin creates and manages codes

Add ADMIN-only endpoints to:
- Create a code with `durationDays` and optional `redeemBefore` and internal note/label.
- List codes with status and safe metadata.
- Revoke an unused code.

Generate codes using a cryptographically secure random generator. Return the raw code **only once**, in the create response. Store only a secure hash; never log or return the raw code or hash again. Normalize input consistently (for example uppercase and remove documented separators). Enforce a unique database constraint on the hash.

Use clear states such as `ACTIVE`, `REDEEMED`, and `REVOKED`; derive expiry from `redeemBefore` or persist it consistently. Validate duration and deadline with documented limits.

### User redeems a code

Add an authenticated user endpoint. The request body must contain only the code, for example:

```json
{"code":"FORMA-XXXX-XXXX"}
```

Get the user ID from the authenticated principal (`CurrentUser.id()`), never from the body. Do not accept user ID, role, plan, expiry, or other privilege fields.

On successful redemption:
1. Verify the code exists, is active, unused, and not past its redemption deadline.
2. Mark it redeemed and record the authenticated user and redemption time.
3. Grant Forma Pro using the existing subscription service/domain methods.
4. Add the plan-change record through the existing subscription audit facility.
5. Commit code redemption, subscription update, and audit atomically.

**Duration behavior:** If the user has no active Pro subscription, start from now. If the user already has active Pro, extend from the existing future expiry. Never shorten an active subscription.

**Concurrency is mandatory:** two users redeeming the same code simultaneously must not both succeed. Use a transaction and row-level lock or an equally safe atomic database operation, plus the unique hash constraint. A second/replayed attempt must fail without changing the second user's plan. Ensure the audit and subscription update cannot commit if redemption fails.

Return a clear success response with the resulting plan and expiry. For invalid, used, expired, or revoked codes, use consistent safe client errors without exposing code-enumeration details. Follow existing `ResponseStatusException` / `ErrorResponse` conventions.

## 4. Database and security

- Verify the actual latest migration number before creating the next migration; do not assume it.
- Add FAQ and redemption-code tables, foreign keys, constraints, and indexes needed by actual queries. Never edit old migrations.
- Ensure entity mappings match the migration exactly. Do not rely on Hibernate `ddl-auto=update` as a replacement for the migration.
- All FAQ and code-management routes are ADMIN-only; user read/redeem routes require authentication.
- Register new request DTOs in `RequestDtosHaveNoPrivilegeFieldsTest` (or the project's equivalent). Never trust client-supplied identity or subscription privileges.
- Reuse subscription locking/audit patterns where possible. Avoid broad changes to existing subscription code.

## 5. Documentation and deliverables

Update/create concise API documentation with exact implemented paths, methods, roles, request/response JSON, validation, errors, FAQ visibility, code lifecycle, and extension behavior. Do not invent contracts.

Deliver:
1. `Forma_Backend_Milestone_2C4B_Source.zip` — full project, including build files, Docker files, `vercel.json`, migrations, docs, `.env.example`, and tests; exclude `.env`, secrets, `.git`, `target`, caches, and build artifacts.
2. `MILESTONE_2C4B_REPORT.md` — changes, files, API contracts, key design/security/concurrency decisions, risks, and verification status.
3. Updated `FORMA_PROJECT_STATE.md`.
4. `MILESTONE_2C4B_TO_2C5_HANDOFF.md`.
5. Updated `LOCAL_VERIFICATION_CHECKLIST.md` with FAQ, valid/invalid/replayed/expired/revoked code, Pro-extension, concurrent redemption, and authorization scenarios.

Do not create another 2C-5 prompt if one is already present in the supplied project. Do not produce the final consolidated Flutter API guide yet; the user wants that after all backend milestones. Update only the relevant API docs now.

## 6. Final honesty check

Do not claim that code compiled, tests passed, migrations ran, or the application deployed. Explicitly report:

**Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.**

If any requirement cannot be implemented safely within this scope, stop at a coherent checkpoint and clearly state what remains. Do not start 2C-5.
