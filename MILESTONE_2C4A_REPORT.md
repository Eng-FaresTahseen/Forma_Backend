# MILESTONE_2C4A_REPORT.md — Support tickets, client–admin messaging, read tracking

**Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.**
Everything below is *implemented* and *statically reviewed* only (read through by Claude, plus a brace/parenthesis and unused-import script over the new files). Nothing was compiled, no test was executed, migration 007 was never run against PostgreSQL, no endpoint was called.

Source of truth: `Forma_Backend_Milestone_2C3_Source.zip`. Latest migration found in the ZIP: `006_admin_subscriptions.sql` → this milestone adds **007**. Scope kept: no FAQ, no redemption codes, no application updates (2C-5), no Flutter, no AI/scheduler change.

## 1. Implemented
- User: create ticket (fixed category enum, subject, first message stored as the first public message; optional `Idempotency-Key`), list own tickets (paginated), ticket details, paginated messages, send message (not on `CLOSED`), close, mark read, unread count.
- Admin: filtered paginated ticket list, ticket detail + safe requester identity + last 20 events, messages, public reply, status change (transition table), optional assignment/unassignment (ADMIN assignees only), internal notes (read/write, separate table), admin read marker, summary counts.
- Status model `OPEN / IN_PROGRESS / RESOLVED / CLOSED`, one pure policy class (`SupportTransitions`) used under row locks. No implicit status changes.
- Per-user cap of **5 active (not CLOSED) tickets**, concurrency-safe via the existing user-row lock; idempotent create via the existing `Idempotency-Key` mechanism.
- Per-side read tracking with timestamps; counts computed in SQL.
- Support-specific event history (`support_event`); nothing written to `subscription_audit`.
- Rate-limit rules for ticket creation and ticket messages.

## 2. Files
**Created (main):** `entity/support/{SupportTicket, SupportMessage, SupportInternalNote, SupportEvent, SupportCategory, SupportTicketStatus, SupportAuthorSide, SupportEventType, SupportTransitions}.java`; `repository/support/{SupportTicketRepository, SupportMessageRepository, SupportInternalNoteRepository, SupportEventRepository, SupportQueryRepository}.java`; `service/{SupportService, AdminSupportService, SupportText}.java`; `controller/{SupportController, AdminSupportController}.java`; `dto/SupportDtos.java`; `db/migrations/007_support_tickets.sql`.
**Created (tests, never run, 63 `@Test`):** `support/SupportTransitionsTest` (4), `support/SupportReadTrackingTest` (9), `support/SupportDtoPrivacyTest` (8), `repository/support/SupportQueryRepositoryTest` (4), `service/SupportServiceTest` (20), `service/AdminSupportServiceTest` (18).
**Created (docs):** `docs/SUPPORT_API.md`, `docs/FORMA_MILESTONE_2C4A_PROMPT.md` (copy of the prompt), `MILESTONE_2C4A_REPORT.md`, `MILESTONE_2C4A_TO_2C4B_HANDOFF.md`.
**Modified:** `security/RateLimitFilter.java` (two rules + one path match, nothing else), `test/.../RequestDtosHaveNoPrivilegeFieldsTest.java` (5 new request DTOs registered), `docs/ADMIN_API.md` (one cross-reference line), `FORMA_PROJECT_STATE.md`, `LOCAL_VERIFICATION_CHECKLIST.md` (section "Milestone 2C-4A additions", 20 scenarios).
**Not touched:** `SecurityConfig` (the existing `/api/admin/**` ADMIN rule and `anyRequest().authenticated()` already cover both route groups), `GlobalExceptionHandler`, `User`, `UserRepository`, `AdminQueryRepository`, old migrations, `.env.example`, `pom.xml`, Docker/Vercel files.

## 3. API contract (summary; exact examples in `docs/SUPPORT_API.md`)
User (any valid token; owner = token subject; other's ticket = 404):
`POST /api/support/tickets` · `GET /api/support/tickets` · `GET /api/support/tickets/{id}` · `GET|POST /api/support/tickets/{id}/messages` · `POST /api/support/tickets/{id}/close` · `POST /api/support/tickets/{id}/read` · `GET /api/support/unread-count`.
Admin (ADMIN only): `GET /api/admin/support/tickets` · `GET /api/admin/support/tickets/{id}` · `GET|POST /api/admin/support/tickets/{id}/messages` · `PATCH /api/admin/support/tickets/{id}/status` · `PUT /api/admin/support/tickets/{id}/assignee` · `GET|POST /api/admin/support/tickets/{id}/notes` · `POST /api/admin/support/tickets/{id}/read` · `GET /api/admin/support/summary`.

## 4. Database (migration 007)
Tables `support_ticket`, `support_message`, `support_internal_note`, `support_event` (idempotent `CREATE TABLE IF NOT EXISTS` + `DO $$` constraint block + `CREATE INDEX IF NOT EXISTS`, the 006 format). FKs: ticket→users CASCADE, assignee→users SET NULL, message/note/event→ticket CASCADE; author/actor ids have **no FK** on purpose (history survives deleting an admin). CHECKs: status, category, subject length, `closed_at` consistent with status, author side, body lengths, event type. Indexes for: a user's list, the admin inbox, status/date/assignee filters, the active-ticket cap (partial), message pagination, unread counts, notes, events. No separate idempotency table: the existing `idempotency_records` is reused. Entities are plain-UUID mappings with no `@Index`; **indexes, FKs and CHECKs exist only through the script** (documented).

## 5. Status and read-tracking decisions
- Admin may close any active ticket (the prompt's "owning user or ADMIN can close"); the extra "ADMIN → CLOSED" rows are in the documented table. ADMIN cannot move a ticket to `OPEN`; same-status requests are 409.
- A user message on a `RESOLVED` ticket neither reopens it nor is refused; it shows up as "awaiting admin response" (active = not CLOSED). Reopening is the admin's explicit `RESOLVED → IN_PROGRESS`.
- Read tracking = four timestamps on the ticket (see `docs/SUPPORT_API.md`). Own messages count as read for the author. Markers are `max(now, newest message of the other side)` and read markers don't touch `lastActivityAt`. The admin inbox is shared (one marker for all admins). "Awaiting admin response" = active ticket whose newest public message is from the user (or no admin reply yet).
- Timestamps use `Clock.instant()` truncated to microseconds, read **after** the ticket lock is taken.

## 6. Security and concurrency decisions
- Identity only from `CurrentUser.id()`; unknown JSON properties ignored (`@JsonIgnoreProperties(ignoreUnknown = true)`); user DTOs structurally contain no status/assignee/author side/user id; five request DTOs registered in `RequestDtosHaveNoPrivilegeFieldsTest`.
- Author side: user routes always `USER` (requester); admin routes `ADMIN` after `AdminSupportService.requireAdmin` re-checks the **database** role on every call (a demoted admin with an old token is refused even if the route rule were bypassed).
- Notes: separate table/entity/repository; `SupportService` has no note repository (guarded by `SupportDtoPrivacyTest`); user views have no field for notes.
- An admin cannot reply/status/assign/note on their own ticket (403) — mirrors the 2C-3 own-request rule.
- Locks: create = `users.lockById` → count active → insert; message/close/read/status/assign = `SELECT … FOR UPDATE` on the ticket (`findByIdForUpdate`). No external calls in transactions. Idempotency replay is checked after the user lock, before the cap.
- 4xx never leaks existence: other user's ticket ≡ unknown id (same 404 text).
- Request/field sizes: validation annotations + service-side re-check; control characters (NUL) rejected so PostgreSQL cannot raise a 500.

## 7. Risks and limitations (none of this was run)
1. **Not compiled.** Likely first-run issues: constructor wiring of the package-private `Clock` constructors, record JSON round trip of `CreateTicketResponse` in `IdempotencyService`, enum `@RequestParam` binding, Mockito generic inference in the new tests.
2. The open-ticket cap rests on the user-row lock, not on a DB constraint; all ticket creation must keep going through `SupportService.create`.
3. The idempotent replay returns the **stored snapshot** (status/read flags as at creation). A key race can return `503` once (existing `IdempotencyService` behaviour).
4. The JSON request body is bounded by validation **after** parsing; there is no servlet-level cap besides the platform's (Vercel 4.5 MB). If this matters, add a gateway/body-size limit later.
5. Rate limiting is per instance and in memory (existing filter). Admin routes are not rate limited.
6. Unread/awaiting counts and the summary are aggregates over `support_ticket`; fine for the expected scale, re-check with `EXPLAIN` if the table grows large (checklist item 2).
7. The shared admin read marker means one admin reading a ticket marks it read for all admins; no per-admin inbox.
8. No notifications (push/email): Flutter must poll (documented intervals). No attachments. No message edit/delete. No ticket search by text. No SLA/escalation. Ticket data is not part of any account-export/erasure flow beyond the FK cascade.
9. Admins can also use the user routes as ordinary users (their own tickets); another admin must handle those.
10. `ddl-auto=update` may create Hibernate's own CHECK/enum constraints before the script runs; the script uses its own constraint names and is idempotent, so both can coexist.
11. Concurrency tests use a `ReentrantLock` emulation, not a database; they prove call ordering only.

## 8. Verification status
**Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.** Static `@Test` count 186 → 249. Manual scenarios: `LOCAL_VERIFICATION_CHECKLIST.md`, section "Milestone 2C-4A additions". FAQ and redemption codes were not implemented; 2C-5 was not started.
