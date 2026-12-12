# Support tickets, client–admin messaging and read tracking (Milestone 2C-4A)

Status: implemented, **not compiled, not run**. Build, tests, SQL execution and runtime: **NOT RUN — explicitly skipped at the user's request.**
Migration: `db/migrations/007_support_tickets.sql`. Not in this milestone: attachments, FAQ and redemption codes (2C-4B), push notifications, edit/delete of messages.

## Conventions
- `/api/support/**` needs a valid access token (any role). The requester/author is always the token subject; **no user id, role, plan, status, assignee or author side is read from a user request** (unknown JSON properties are ignored).
- `/api/admin/support/**` is ADMIN-only through `SecurityConfig` (`/api/admin/**` rule): no/invalid token → 401, USER → 403. The service re-checks the caller's role in the database (defence in depth).
- Error shape (unchanged): `{"status","error","message","errors"?,"timestamp"}`.
- Timestamps are ISO-8601 UTC instants (microsecond precision). Dates in filters are `YYYY-MM-DD`, inclusive, UTC.
- **Plain text only.** `subject`, `body` and notes are stored and returned exactly as sent (trimmed). The server never produces or sanitises HTML. **Flutter must render them as plain text (`Text(...)`), never as HTML/Markdown.** Newlines (`\n`) are kept; NUL and other control characters are rejected (400).
- A ticket id that does not exist **or belongs to someone else** answers the same `404 {"message":"We could not find that ticket."}` on every user route.
- Pagination reuses the 2C-3 shape `{"items":[...],"page":0,"size":20,"totalItems":N,"totalPages":N}` (`page` 0-based, ≤ 100000).

## Categories (fixed; any other value → 400)
`ACCOUNT`, `SUBSCRIPTION`, `WORKOUT`, `NUTRITION`, `AI_COACH`, `BUG_REPORT`, `OTHER`.

## Statuses and transitions
Statuses: `OPEN` (new), `IN_PROGRESS`, `RESOLVED`, `CLOSED`. "Active" = not `CLOSED`.

| Actor | From | To | Allowed |
|---|---|---|---|
| ADMIN | OPEN | IN_PROGRESS | Yes |
| ADMIN | OPEN | RESOLVED | Yes |
| ADMIN | IN_PROGRESS | RESOLVED | Yes |
| ADMIN | RESOLVED | IN_PROGRESS | Yes (explicit reopen) |
| ADMIN | OPEN / IN_PROGRESS / RESOLVED | CLOSED | Yes |
| USER (owner) | OPEN / IN_PROGRESS / RESOLVED | CLOSED | Yes |
| Any | CLOSED | anything | **No** (terminal) |
| Any | same status | same status | No |
| USER | any | IN_PROGRESS / RESOLVED / OPEN | No (no such route) |
| ADMIN | any | OPEN | No (OPEN is only the initial state) |

A refused transition is `409`. Status changes are made under a row lock (`SELECT … FOR UPDATE` on the ticket), so two concurrent changes are serialised and the loser sees the new state. **No status ever changes implicitly**: sending a message, reading, or marking read never moves a ticket (a user message on a `RESOLVED` ticket leaves it `RESOLVED`; it then counts as "awaiting admin response" until an admin acts). Messages are accepted on every active status and refused (409) on `CLOSED`.

Admin extras (documented decisions): an ADMIN cannot reply to, change the status of, assign, or add notes to **a ticket they requested themselves** (403, as in 2C-3 "cannot decide your own request"); reading and the read marker are allowed. Assignment of a closed ticket is refused (409).

## Limits
| What | Limit |
|---|---|
| `subject` | 1–120 chars after trim |
| user/admin message `body`, `firstMessage` | 1–4000 chars after trim |
| internal note `body` | 1–2000 chars after trim |
| Active (not CLOSED) tickets per user | **5**; the 6th create → `409 "You already have 5 open support tickets. Please close one before opening another."` |
| Tickets list `size` | 1–50 (default 20) |
| Messages / notes `size` | 1–100 (default 50) |
| Admin tickets list `size` | 1–100 (default 20) |
| Rate limit (per user, per instance, in memory) | `POST /api/support/tickets` 10/min; `POST /api/support/tickets/{id}/messages` 30/min → `429` |

## Idempotent create
`POST /api/support/tickets` accepts the optional header `Idempotency-Key` (≤128 chars) — the project-wide convention (`IdempotencyService`, table `idempotency_records`, scope = user + endpoint `POST /support/tickets`, kept 30 days). A repeated key returns the **original** response (status 201 again, same ticket) and creates nothing; the stored answer is a snapshot (e.g. `status` is the value at creation time). A key reused on another endpoint → 422. Two identical requests at the same instant: one wins, the other may get `503` "already being processed" — retry and it gets the stored answer. Generate one random key (UUID) per "Send" tap and reuse it on retries.

## User routes (`/api/support`)

### `POST /api/support/tickets` → 201
```json
{ "subject": "Knee pain on squats", "category": "WORKOUT", "firstMessage": "The plan has deep squats every day…" }
```
Response:
```json
{ "ticket": { "id": "…", "subject": "Knee pain on squats", "category": "WORKOUT", "status": "OPEN",
              "createdAt": "2026-12-12T10:00:00Z", "updatedAt": "2026-12-12T10:00:00Z",
              "lastActivityAt": "2026-12-12T10:00:00Z", "closedAt": null, "hasUnread": false },
  "firstMessage": { "id": "…", "authorSide": "USER", "body": "The plan has deep squats every day…", "createdAt": "2026-12-12T10:00:00Z" } }
```
The first message is the first public message of the thread (not a separate field). 400 invalid/blank/too long/unknown category; 409 cap reached.

### `GET /api/support/tickets?page=0&size=20`
Own tickets only, newest activity first (`lastActivityAt desc, id desc`). Items are `ticket` objects as above.

### `GET /api/support/tickets/{ticketId}` → `ticket` (404 if not yours)

### `GET /api/support/tickets/{ticketId}/messages?page=0&size=50`
Public messages only, **oldest first** (`createdAt asc, id asc` — total, stable order). Item: `{"id","authorSide":"USER|ADMIN","body","createdAt"}` (no author id, no admin identity).

### `POST /api/support/tickets/{ticketId}/messages` → 201
`{"body":"Thanks, I will try that."}` → `MessageView` with `authorSide:"USER"`. 409 if the ticket is closed.

### `POST /api/support/tickets/{ticketId}/close` → `ticket` (status `CLOSED`)
409 if already closed.

### `POST /api/support/tickets/{ticketId}/read` → `ticket`
Explicit read marker: `userLastReadAt` becomes now (never earlier than the newest admin message). `hasUnread` becomes `false`. No hidden side effects on any GET.

### `GET /api/support/unread-count` → `{"unreadTickets":2,"unreadMessages":5}`
`unreadTickets` = own tickets with at least one admin public message newer than the user's read marker; `unreadMessages` = number of such admin public messages. Counted in SQL. **Internal admin notes never count** and never appear anywhere under `/api/support`.

## Admin routes (`/api/admin/support`)

### `GET /api/admin/support/tickets`
Filters (all optional, combinable; enum values are case-sensitive upper case, invalid → 400):
`status`, `category`, `requesterId` (uuid), `createdFrom`, `createdTo` (dates, `createdTo` ≥ `createdFrom`), `unreadByAdmin` (true/false), `awaitingAdmin` (true/false), `assigned` (true = has assignee, false = unassigned), `assigneeId` (uuid; cannot be combined with `assigned=false`), `page`, `size`.
Order: `lastActivityAt desc, id desc`. One page query + one batch lookup of requesters/assignees (no N+1). Item:
```json
{ "id":"…","subject":"…","category":"BUG_REPORT","status":"OPEN","createdAt":"…","updatedAt":"…","lastActivityAt":"…","closedAt":null,
  "lastUserMessageAt":"…","lastAdminMessageAt":null,"assignedAdminId":null,"assignedAdminName":null,
  "unreadByAdmin":true,"awaitingAdminResponse":true,
  "requester":{"id":"…","publicId":"ab12cd34","name":"Sam","email":"sam@example.com","accountCreatedAt":"…"} }
```
`requester` contains **only** those five fields: never a password hash, tokens, plan/subscription data or any profile/health data.

### `GET /api/admin/support/tickets/{ticketId}` → `{"ticket":{…as above…},"recentEvents":[{"id","eventType":"CREATED|STATUS_CHANGED|ASSIGNED|UNASSIGNED","actorId","fromValue","toValue","createdAt"}]}` (latest 20, newest first). 404 unknown.

### `GET /api/admin/support/tickets/{ticketId}/messages?page&size` → public messages, oldest first; item `{"id","authorSide","authorUserId","body","createdAt"}`.

### `POST /api/admin/support/tickets/{ticketId}/messages` → 201
`{"body":"Please try a box squat for two weeks."}`. `authorSide` is `ADMIN`, derived from the caller's verified database role; `authorUserId` = the calling admin. 409 on a closed ticket; 403 on own ticket. Does not change the status.

### `PATCH /api/admin/support/tickets/{ticketId}/status`
`{"status":"IN_PROGRESS"}` → `AdminTicketView`. Allowed values per the table; forbidden → 409 (e.g. `CLOSED → anything`, `IN_PROGRESS → OPEN`, same status). Writes a `STATUS_CHANGED` event.

### `PUT /api/admin/support/tickets/{ticketId}/assignee` (optional assignment)
`{"assigneeId":"<admin user uuid>"}` assigns, `{"assigneeId":null}` (or `{}`) unassigns. The assignee must be an ADMIN in the database (else 400). Re-assigning the same admin changes nothing and writes no event. Writes `ASSIGNED` / `UNASSIGNED` events (support-specific `support_event`, not `subscription_audit`). 409 on a closed ticket.

### `GET /api/admin/support/tickets/{ticketId}/notes?page&size` · `POST …/notes` → 201
Internal notes: `{"body":"User is on the old app version."}` → `{"id","authorAdminId","body","createdAt"}`. Stored in a separate table (`support_internal_note`); append-only; ADMIN-only; plain text ≤2000. They touch no message, read marker, status or user-visible field.

### `POST /api/admin/support/tickets/{ticketId}/read` → `AdminTicketView`
Admin read marker (`adminLastReadAt`). The admin inbox is **shared**: one marker for all admins.

### `GET /api/admin/support/summary`
```json
{ "generatedAt":"…","openTickets":3,"inProgressTickets":2,"resolvedTickets":1,"closedTickets":9,
  "activeTickets":6,"unassignedActiveTickets":4,"awaitingAdminResponse":5,"unreadByAdmin":2,"assignedToMe":1 }
```
One SQL aggregate (`count(*) FILTER …`), nothing is loaded into memory.
- `openTickets` = status `OPEN`; `activeTickets` = not `CLOSED`; `unassignedActiveTickets` = active with no assignee; `assignedToMe` = active assigned to the caller.
- **`awaitingAdminResponse`** = active ticket (not `CLOSED`) that has a user public message and either no admin public message yet **or** a user public message newer than the latest admin public message.
- **`unreadByAdmin`** = ticket whose newest user public message is newer than `adminLastReadAt` (or the admin side never read it).

## Read tracking (design)
Timestamps on the ticket: `lastUserMessageAt`, `lastAdminMessageAt` (newest public message per side), `userLastReadAt`, `adminLastReadAt`. Creating/sending a message marks the author's own side as read up to that message. A marker is `max(now, newest message of the other side)`, so clock skew between instances cannot leave a read message unread. Read markers do **not** change `lastActivityAt` (reading never reorders lists). Internal notes are in another table and never touch these timestamps.

## What Flutter should poll (no push in this milestone)
- User: `GET /api/support/unread-count` for the badge — on app start/resume and about every 60 s while the app is in the foreground. Open support screen: `GET /api/support/tickets`. Open thread: `GET …/messages` about every 15–30 s while visible, then `POST …/read`.
- Admin: `GET /api/admin/support/summary` about every 60 s; `GET /api/admin/support/tickets?awaitingAdmin=true` (or `unreadByAdmin=true`) for the inbox.
- Do not poll more often than these; `/api/support` writes are rate limited.

## Status codes
`200/201` ok · `400` validation (`errors` map for bean validation) · `401` token · `403` not ADMIN / own ticket (admin) · `404` unknown or not-yours ticket · `409` cap reached, closed ticket, forbidden transition · `422` idempotency key reused on another endpoint · `429` rate limit · `503` idempotent request in flight.

## Database (migration 007)
`support_ticket` (FK `user_id`→`users` ON DELETE CASCADE, FK `assigned_admin_id`→`users` ON DELETE SET NULL, CHECK status/category/subject/closed_at consistency), `support_message` (FK ticket CASCADE, CHECK side/body; author id without FK so history survives deleting an admin), `support_internal_note`, `support_event`. Indexes: user list `(user_id,last_activity_at DESC,id DESC)`, inbox `(last_activity_at DESC,id DESC)`, `(status,last_activity_at DESC,id DESC)`, `created_at`, partial assignee, partial `(user_id) WHERE status<>'CLOSED'` (cap), messages `(ticket_id,created_at,id)` and `(ticket_id,author_side,created_at)`, notes, events. Hibernate `ddl-auto=update` would create only bare tables; **run the script** for FKs, CHECKs and indexes.
The open-ticket cap is enforced by the service under the user-row lock (`users.lockById`, the 2C-3 convention), not by a DB constraint.
