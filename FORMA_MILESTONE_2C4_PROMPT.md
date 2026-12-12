# FORMA BACKEND — MILESTONE 2C-4
## Support tickets, FAQ and client-admin messaging

You are working on the existing **Forma backend** in a fresh conversation. The user attaches only `Forma_Backend_Milestone_2C3_Source.zip` and this prompt. The ZIP is the source of truth: list it first, read `FORMA_PROJECT_STATE.md`, `MILESTONE_2C3_TO_2C4_HANDOFF.md`, `docs/ADMIN_API.md`, `docs/ROLES_AND_ADMIN.md` if present, then only the files you must touch. Do not ask for other files or history.

## Mandatory constraints (token saving)
- Implement **2C-4 only**. Not 2C-5 (app updates), no Flutter UI, no payments, no scheduler changes.
- Do **not** run Maven/Gradle/Docker, tests, builds, benchmarks, dependency installs; no live DB/Supabase/AI/GitHub calls; no commits, pushes, merges or deploys; do not modify secrets/Vercel settings.
- You may add a few focused test source files but never execute them. Mark every report `NOT RUN - explicitly skipped at the user's request`; never claim compiled/passing/deployed.
- Static review only, plus a local verification checklist for the user.

## Reuse (verify in the ZIP; do not duplicate)
`/api/admin/**` is ADMIN-only via `SecurityConfig`; caller = `CurrentUser.id()`; roles come from the DB; errors via `ResponseStatusException` -> `ErrorResponse`; pagination/DTO/ownership (404 for others' ids) conventions and `AdminQueryRepository.users(ids)` / `SubscriptionDtos.PageOf` from 2C-3; mass-assignment guard test `RequestDtosHaveNoPrivilegeFieldsTest` (register new request bodies; no `userId`/`role`/`plan` fields). Next migration: **007** (verify).

## Scope
1. **Tickets**: a user creates a ticket (subject, category from a fixed enum, first message), lists/gets/closes only their own tickets, and sees status. Status: OPEN, IN_PROGRESS (or ANSWERED), RESOLVED/CLOSED — define one clear transition table, enforce it server-side, no re-opening a CLOSED ticket unless you document why. Bound per-user open tickets (e.g. max 5 open) and message/subject lengths; no attachments in this phase.
2. **Messages**: threaded messages per ticket from user or admin; author side derived from the authenticated principal/role, never from the request; messages append-only; pagination with bounded size and stable ordering (createdAt, id). Plain text only; document that clients must not render as HTML.
3. **Admin**: list/filter tickets (status, category, user, date, unread-by-admin), view a ticket with safe requester identity (no hash/tokens/health data), reply, change status, assign optional (admin id), internal notes visible only to admins (separate field/table, never in user DTOs).
4. **Read tracking / counts**: per-side last-read marker or unread flag; admin dashboard counts (open/unassigned/awaiting-admin) as a small additive endpoint under `/api/admin/support/...` computed in the database. User-visible unread count endpoint.
5. **FAQ**: public-to-authenticated read-only list of FAQ entries (question, answer, category, sort order, active flag) and ADMIN CRUD under `/api/admin/faq`. Seed nothing sensitive; optional small idempotent seed in the migration.
6. **Abuse/integrity**: rate-limit-friendly design (reuse existing `RateLimitFilter` conventions only if trivial), duplicate-submission protection, concurrency-safe status changes (row lock like `SubscriptionService`), audit of admin status/assignment changes (extend a table, do not build a competing facility), IDOR protection on every user route, no data leaks in 4xx messages.
7. Migration **007** with real table/column names, indexes justified by queries, CHECK constraints for statuses/categories; entities consistent with SQL; never edit old migrations.
8. No push notifications/email in this phase; document polling endpoints the Flutter client can use.

## Deliverables
1. Complete updated source ZIP (full project, not `src/` only; include pom, Docker files, vercel.json, migrations, docs, `.env.example`; exclude `.env`, secrets, `.git`, `target`, caches).
2. `MILESTONE_2C4_REPORT.md` (summary, files, decisions, contracts, risks, verification status), updated `FORMA_PROJECT_STATE.md`, `MILESTONE_2C4_TO_2C5_HANDOFF.md`, `docs/SUPPORT_API.md` (exact endpoints, permissions, JSON, transitions, errors), updated `LOCAL_VERIFICATION_CHECKLIST.md`.
3. Do **not** write the 2C-5 prompt if the user already has `FORMA_MILESTONE_2C5_PROMPT.md`; say so in the report.
If scope cannot be finished, stop at a coherent checkpoint and report honestly what remains.
