# FORMA BACKEND — MILESTONE 2C-2 OF 5
## USER/ADMIN roles, secure bootstrap and authorization foundation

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
Use the complete source ZIP and handoff from 2C-1, together with previous milestone reports, the updated `FORMA_PROJECT_STATE.md`, current auth/security/API docs, and all five 2C prompt files if supplied. This phase depends on 2C-1; do not reimplement the scheduler. If the 2C-1 handoff says it is incomplete, record the exact blocker and avoid breaking the existing AI flow while completing only the safe role work.

## Scope — implement ONLY role-based authorization foundation
Do not build dashboard/analytics, user management screens/APIs, subscription requests, support messaging or app updates yet. Later phases will build on this security layer.

### 1. Audit the existing authentication and token lifecycle first
Inspect the actual source for:
- `User` entity and user migration/schema.
- Signup, login, refresh and logout services/controllers.
- JWT creation, validation and revocation/refresh behavior.
- JWT authentication filter and security context population.
- `SecurityFilterChain`, CSRF/session settings, public route list and custom filters (including rate limiting).
- Existing exception handling and exact JSON 401/403 response shapes.
- Any existing role/authority field or Spring default in-memory user configuration.

Do not assume the old notes are accurate. Preserve current login/refresh/logout contracts and all non-admin authenticated routes.

### 2. Roles and safe defaults
Implement exactly the required application roles initially:
- `USER`
- `ADMIN`

Requirements:
- Existing users are safely backfilled/defaulted to `USER` by the next correct SQL migration where needed.
- Public signup always creates `USER`, regardless of any role/admin field submitted by the client. Prefer rejecting unexpected privilege fields or ignoring them safely; document actual behavior.
- No profile/update DTO or entity binding may allow a user to modify their role or promote themselves.
- Use Spring authorities consistently (for example `ROLE_USER` and `ROLE_ADMIN`).
- Keep internal plan (`FREE`/`PREMIUM`) separate from role. A Premium user is not an administrator.
- Do not rename existing database columns/enums unnecessarily.

### 3. Role-loading and token compatibility decision
Inspect whether roles should be loaded from the database per authenticated request or embedded in JWT claims. Choose the safest design for the current token refresh/revocation behavior and document trade-offs.
- Do not trust a role provided in request JSON, headers or query parameters.
- If role is put in JWT, consider stale access tokens after role change/demotion and define a safe invalidation/refresh approach.
- Existing JWTs without a role claim must continue safely as `USER` or require a clearly documented safe refresh path. They must never be implicitly treated as ADMIN.
- If a database lookup is chosen, avoid unnecessary duplicate queries where possible, but prioritize immediate role revocation correctness.

### 4. Secure first-Admin provisioning
Provide a secure way to promote/provision the first ADMIN using trusted server-side configuration or an explicit one-time administrative command.
- Do not create public admin registration or role-change endpoints.
- Do not hardcode usernames/passwords/tokens.
- Do not allow an arbitrary user to claim a bootstrap field.
- If using a bootstrap environment variable/token, document its exact name, how it binds to a known existing account, one-time behavior, how it is disabled/removed after use, and how credentials are rotated. Never log the value.
- Prefer an operationally explicit approach that cannot silently promote any account that happens to sign up with an attacker-chosen email.

### 5. Enforce server-side admin authorization
- Only `ADMIN` may access `/api/admin/**`.
- Unauthenticated admin requests must retain the current 401 JSON shape.
- Authenticated `USER` requests to admin paths must return the current 403 JSON shape.
- Keep public signup/login/refresh/logout routes exactly as required by the current app.
- Do not weaken CSRF/session/stateless settings or bypass existing authentication/rate-limit filters.
- Ensure no accidental Spring generated password/in-memory authentication path is active in the deployed security configuration.

A minimal protected `GET /api/admin/me` may be added to verify the current admin identity/role, but only if it fits existing controller conventions and does not expose sensitive data. Do not add dashboard metrics.

### 6. Persistence, docs and regression safety
- Add the next correctly numbered idempotent role migration if required. Inspect real table/column names first.
- Keep JPA mapping and SQL migration consistent.
- Document first-admin bootstrap, role semantics, JWT compatibility, public routes, and 401/403 behavior.
- Check existing user/profile update flows for mass assignment. Close only role-related privilege escalation without breaking legitimate profile updates.
- Add only a few focused test source files if straightforward: signup always USER, malicious role ignored/rejected, USER forbidden, ADMIN allowed, unauthenticated 401, old JWT behavior. Do not run them.

### Explicit exclusions
Do NOT implement admin dashboard/analytics, paginated user management, Pro subscription request/approval, support tickets/chat, FAQ CMS, GitHub Releases or application updates.

### Handoff
Deliver `MILESTONE_2C2_REPORT.md`, updated `FORMA_PROJECT_STATE.md`, `MILESTONE_2C2_TO_2C3_HANDOFF.md`, a complete source ZIP, `LOCAL_VERIFICATION_CHECKLIST.md`, and the ready-to-use `FORMA_MILESTONE_2C3_PROMPT.md`. Stop after 2C-2.
