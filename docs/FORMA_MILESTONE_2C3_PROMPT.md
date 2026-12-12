# FORMA BACKEND — MILESTONE 2C-3 OF 5
## Admin dashboard, user management, AI analytics and manual Forma Pro subscriptions

## COMMON PROJECT CONTEXT AND RULES — READ BEFORE IMPLEMENTING

You are continuing the EXISTING Forma backend. You do not have the previous chat history. Use the complete source ZIP, current phase reports/handoffs, and project documents supplied by the user. The actual source code in the latest complete ZIP is authoritative when older notes or the project-state ledger disagree.

### How to use the five prompt files
The user may upload all five `FORMA_MILESTONE_2C*_PROMPT.md` files together so you can understand the complete roadmap. Read them as context, but **implement only the single phase that the user explicitly selects** (the phase named in the prompt they ask you to execute). Do not start the other four phases, even if their prompts are attached. Do not combine phases or silently pull later-phase features into the current scope. At the end, stop and hand off to the next phase.

### Project identity and technology — verify against the ZIP
- Product: Forma fitness and nutrition application. The Flutter client is developed separately; this task is backend-only.
- Known backend baseline: Spring Boot 4.0.0, Java 21 in the Maven project, PostgreSQL, JWT (`jjwt` 0.12.6), Hibernate 7, base package `com.ft.forma`.
- Deployment is GitHub-connected Vercel using a container (`vercel.json` has used `{"framework":"container"}`); inspect the supplied `Dockerfile`, `pom.xml`, and configuration rather than assuming their current details. Do not change deployment architecture in this phase.
- Existing major app features include authentication, profile, workout, nutrition, progress, groups, AI Coach and usage tracking. Preserve all existing behavior and contracts unless the current phase explicitly adds to them.
- Existing internal plan values are `FREE` and `PREMIUM`. Customer-facing wording may be `Forma Free` and `Forma Pro`; do not rename internal enum/database values for display purposes.
- No online payment gateway is part of Milestone 2C. Forma Pro is manually reviewed and activated by an administrator.

### Current AI/provider context — verify against the latest source
Milestone 1 introduced a provider-neutral AI foundation. Known names from the earlier implementation include `AiRouter`, `AiRequest`, `AiProvider`, provider adapters for Groq/OpenRouter/Gemini, routing/capability detection, provider health tracking, and usage recording. Known call sites include `CoachService`, `CoachConversationService` (conversation chat and summaries), and `FoodAnalysisService`. The current source ZIP and its reports determine the exact implementation and class names.

Provider environment variable names are exactly:
- `GROQ_API`
- `OPENROUTER_API`
- `GEMINI_API`

Do not rename them or add `_KEY`. Preserve legacy Gemini aliases only if they exist in the current source. Existing AI quota behavior is expected to reserve quota before an operation and refund it exactly once when the operation fails. Do not hold a database transaction/connection open while waiting for a slow provider call.

The current work history says Milestones 2A and 2B added persistent coach conversations/context/summaries, structured responses (`TEXT`, `WORKOUT_PLAN`, `NUTRITION_PLAN`), image/vision requests, food image analysis, and image quotas. The user reported successful local tests after this work, but you must verify the actual files and reports in the supplied ZIP. **The shared Premium-priority AI scheduler was specifically identified as still missing after 2B** and is the first phase below. Do not assume any feature exists merely because this paragraph mentions it.

### User's execution constraint — conserve Claude tokens
This instruction is mandatory for every sub-phase:
- **Do not run Maven tests, Maven compile/package, Docker builds, Gradle, test runners, benchmarks, dependency installation, or build commands.**
- Do not troubleshoot missing Maven/Docker, Maven Central/network errors, or environment setup. Do not spend tokens trying to make the coding environment build-capable.
- Do not call real Groq, OpenRouter, Gemini, GitHub or other external APIs for validation.
- Do not connect to Supabase, production, or any live database. Do not run migrations against a live database.
- Do not push, commit, merge, switch branches, deploy, edit Vercel settings, or modify production environment variables/secrets. The user handles Git and deployment.
- Preserve existing tests. You may add a small number of focused test source files only when they are straightforward and useful, but **do not execute them**. Do not create a large test suite for this task.
- Perform careful source inspection and static review. Every test/build/runtime result must be labelled exactly or equivalently: `NOT RUN — explicitly skipped at the user's request`. Never imply code compiled, tests passed, or deployment succeeded.
- Provide a concise `LOCAL_VERIFICATION_CHECKLIST.md` with commands and meaningful manual scenarios for the user to run locally.

### Implementation discipline
- Inspect the actual relevant source files, current migrations, `.env.example`, API docs, auth/security configuration, and prior phase handoff before editing.
- Do not rely on stale project-state summaries if the source ZIP disagrees. Record discrepancies in the report and update the state ledger to match the actual code.
- Reuse the existing entities, repositories, services, exception handling, DTO style, authentication principal, migration strategy, and package layout. Do not create duplicate/parallel architecture or rewrite completed milestones.
- Preserve existing API compatibility and response/error shapes. Add new endpoints only where this phase requires them.
- Use DTOs, validate user-controlled input, enforce authorization on the server, and avoid returning raw JPA entities.
- Use the repository's existing numbered SQL migration convention (known location: `db/migrations/`, if still present). Add the next correct migration; make it safe/idempotent in the project's established style. Never rewrite historical migrations. Keep schema and entity mappings consistent.
- Avoid process-local in-memory state for anything that must coordinate across multiple Vercel container instances.
- Do not log or include secrets. Never copy `.env`, provider keys, database credentials, JWT secrets, tokens, private keys or personal data into reports or ZIPs. `.env.example` must contain names/placeholders only.

### Required delivery at the end of this sub-phase
Deliver all of the following before stopping:
1. A **complete updated backend source ZIP**, not a `src/`-only ZIP. Include `pom.xml`, `Dockerfile`, `vercel.json`, the full `src/`, migrations, docs, `.env.example`, Maven wrapper if present, and other required project files. Exclude `.env`, secrets, `.git/`, `target/`, `node_modules/`, caches and temporary files.
2. `<PHASE>_REPORT.md`: exact implementation summary, changed/created files, decisions, schema/migrations, API contracts, config names, risks, limitations, and verification status.
3. Updated cumulative `FORMA_PROJECT_STATE.md`: distinguish implemented, statically reviewed, user-reported locally tested, and not verified. List remaining phases accurately.
4. `<PHASE>_TO_<NEXT>_HANDOFF.md`: exact source state, important class names, routes/contracts, migration numbers, configuration, unresolved issues and precise next instructions.
5. The next phase prompt file named in this prompt. Keep it aligned with the next phase in this five-phase sequence.
6. Updated API/configuration/migration docs where relevant and a `LOCAL_VERIFICATION_CHECKLIST.md`.

List the contents of the delivered ZIP in the report. If you cannot finish the whole scope within the available session budget, stop at a coherent checkpoint and deliver the partial complete source ZIP plus a truthful report, state ledger and handoff. Do not silently omit work or claim completion. Never ask the user to repeat information already present in the uploaded ZIP, reports, handoffs or prompts.


## Required inputs
Use the complete source ZIP and handoff from 2C-2, all prior milestone reports/handoffs, the latest cumulative `FORMA_PROJECT_STATE.md`, current entity/schema/API/security docs, and all five 2C prompt files if supplied. This phase depends on the USER/ADMIN foundation from 2C-2. Reuse its ADMIN authorization; do not invent a second role system. If the role foundation is missing or demonstrably unsafe, stop the affected admin work and report the exact prerequisite rather than bypassing security.

## Scope — implement ONLY these two related areas
A. Admin dashboard, analytics and paginated user management.
B. Manual Forma Pro subscription request/review/activation lifecycle.

Do not implement support tickets, FAQ CMS, GitHub Releases or app updates here.

## Part A — Admin dashboard, analytics and user management

### 1. Admin dashboard summary
Create protected admin endpoints following existing conventions. Provide where supported by actual persisted data:
- Total registered users.
- `FREE` and `PREMIUM` user counts (client wording may say Forma Free / Forma Pro).
- Registrations over a validated date range, grouped by day/week/month where useful.
- Active and expired Premium subscription counts if `subscriptionExpiresAt` or equivalent exists and supports a correct distinction.
- Total AI operations and success/failure counts.
- Rate-limit counts where recorded.
- Text versus vision/food-analysis usage.
- Food image-analysis usage and image quota consumption.

### 2. AI usage analytics
Use actual persisted usage data (known earlier table name: `ai_usage_event`; verify exact schema) and food-analysis quota data. Provide filters/aggregates grouped by:
- Provider and model.
- Plan (`FREE`/`PREMIUM`).
- Feature/request type.
- Date/day or selected date range.
- Success/failure and failure kind where persisted.
- Latency and token totals/averages only when actually recorded.

Never fabricate an analytics metric. If the current schema does not persist it, say `not recorded/not available` in the report/API documentation instead of estimating it. Do not store prompts, photos, base64 content, passwords, provider keys or unrelated health/profile details for analytics.

### 3. Paginated admin user management
Provide secure ADMIN-only APIs for:
- Paginated user listing with bounded page size and stable sorting.
- Search on safe identifiers such as email/username, only if present in the schema.
- Filters by plan, account status, registration date or subscription state only where supported.
- Individual safe user summary/details.
- Current plan and expiry display.
- Per-user AI/vision usage summary.

Return dedicated DTOs, never raw `User` or other JPA entities. Never expose password hashes, refresh tokens, JWTs, secrets or unnecessary sensitive profile/fitness/health data.

### 4. Query and performance requirements
- Use database aggregate queries/projections for counts and charts; do not load entire user/usage tables into application memory.
- Use pagination and cap page sizes.
- Validate date ranges, sorting and filter values.
- Avoid N+1 query patterns.
- Add indexes only when justified by real query patterns and include the next numbered migration.
- Every admin endpoint must use the ADMIN authorization established in 2C-2.

Suggested API shapes (adapt to existing conventions and document exact final contracts):
- `GET /api/admin/dashboard/summary`
- `GET /api/admin/analytics/ai`
- `GET /api/admin/analytics/registrations`
- `GET /api/admin/users?page=...&size=...&q=...`
- `GET /api/admin/users/{userId}`
- `GET /api/admin/users/{userId}/usage`

Do not break existing public user API contracts.

## Part B — Manual Forma Pro subscription lifecycle (no payments)

### 5. Product rules
- Internal plan values remain `FREE` and `PREMIUM`.
- Customer-facing Flutter text may show `Forma Free` and `Forma Pro`.
- There is **no payment gateway**. Do not add Stripe, Paymob, PayPal, payment links, billing tokens or payment processing.
- Admins manually review requests and activate/extend/deactivate Premium.
- Preserve the existing effective-plan expiration logic (known prior method name: `User.getEffectivePlan()`; verify source). An expired Premium subscription must resolve to effective `FREE`.

### 6. Subscription request persistence and lifecycle
Add a persistent request model using existing entity/repository/service/controller patterns. It should include:
- Request ID and owning user.
- Requested plan (initially `PREMIUM`).
- Optional user reason/message.
- Status: at least `PENDING`, `APPROVED`, `REJECTED`; include `CANCELLED` only if user cancellation is supported.
- Created/updated timestamps.
- Reviewing admin and review timestamp.
- Optional admin decision note.

User capabilities:
- Submit a Forma Pro request.
- List/view only their own requests and statuses.
- View request details.
- Cancel a pending request only if safe and documented.

Prevent duplicate active pending requests for the same user, ideally at both service and database level where the database supports an appropriate constraint. Derive owner from authenticated principal; never accept a client-supplied user ID as authority.

### 7. Admin review and subscription operations
Only ADMIN can:
- List/filter pending and historical requests.
- View the requester’s safe identity and current subscription summary.
- Approve or reject with optional decision note.
- On approval, set the existing user's plan to `PREMIUM` and require an explicit future expiry date/duration.
- Manually activate, extend or deactivate a user's subscription through a protected admin operation.

Requirements:
- Use a transaction for each request-state and account-plan update.
- Prevent duplicate approval, repeated processing, conflicting decisions and stale concurrent updates.
- Maintain an audit trail of who changed plan/expiry, when, action, and optional reason/decision note. Reuse an existing audit system if present; do not create duplicate audit mechanisms.
- Validate expiry is in the future and handle extensions/deactivation explicitly.
- User cannot set their own plan or another user's plan.
- Review existing profile/update request DTOs and mappers for mass assignment that could modify subscription fields; close privilege escalation without breaking normal profile editing.
- Reuse the existing user plan and expiry logic; do not create a second subscription state machine or competing source of truth.

Suggested API shapes (adapt to existing route conventions and document exact final contracts):
- `POST /api/subscription-requests`
- `GET /api/subscription-requests`
- `GET /api/subscription-requests/{requestId}`
- `POST /api/subscription-requests/{requestId}/cancel` (only if supported)
- `GET /api/admin/subscription-requests`
- `POST /api/admin/subscription-requests/{requestId}/approve`
- `POST /api/admin/subscription-requests/{requestId}/reject`
- `PUT /api/admin/users/{userId}/subscription` or equivalent for manual activation/extension/deactivation.

### 8. Migration, API docs and focused tests
- Add next correctly numbered migration(s), using actual schema/table/column names. Preserve existing migration history.
- Document all dashboard/analytics/user/subscription routes, parameters, request and response JSON, permissions, status transitions, validation and error codes.
- Add a few focused test source files if straightforward: USER denied/ADMIN allowed, aggregate totals, pagination, no leaked sensitive fields, duplicate pending request, request ownership, approve/reject idempotency, expiry behavior and self-promotion attempt. Do not run them.

### Explicit exclusions
Do NOT implement support tickets/client-admin messaging, FAQ CMS, GitHub Releases, Android update check/download, Flutter UI, or payment processing.

### Manual verification checklist
Include USER-vs-ADMIN access checks, dashboard empty/non-empty totals, analytics date validation, pagination/search/filter behavior, safe user DTO output, duplicate request blocking, own-request IDOR protection, approval/rejection, explicit expiry, expiry-to-FREE behavior, extension/deactivation, repeated approval and malicious profile-update fields. Mark every check as not executed in this environment.

### Handoff
Deliver `MILESTONE_2C3_REPORT.md`, updated `FORMA_PROJECT_STATE.md`, `MILESTONE_2C3_TO_2C4_HANDOFF.md`, the complete source ZIP, updated API/migration docs, `LOCAL_VERIFICATION_CHECKLIST.md`, and the ready-to-use `FORMA_MILESTONE_2C4_PROMPT.md`. Stop after 2C-3.
