# FORMA BACKEND — MILESTONE 2C-4A
## Support Tickets, Client–Admin Messaging, and Read Tracking

You are working on the existing **Forma Spring Boot backend**.

This is a fresh conversation. The user attaches only:
1. `Forma_Backend_Milestone_2C3_Source.zip` — the complete backend after Milestone 2C-3.
2. This prompt: `FORMA_MILESTONE_2C4A_PROMPT.md`.

The attached source ZIP is the source of truth. Do not rely on previous chat history or assumed project structure.

---

## 1. Mandatory scope and token-saving rules

- Implement **Milestone 2C-4A only**: Support Tickets, ticket messages, admin support operations, internal admin notes, read tracking, and support counts.
- Do **not** implement FAQ. FAQ belongs to Milestone 2C-4B.
- Do **not** implement Forma Pro redemption codes. They belong to Milestone 2C-4B.
- Do **not** implement application updates (2C-5), Flutter UI, payments, AI scheduler changes, or unrelated features.
- Do not run Maven, Gradle, Docker, tests, builds, benchmarks, dependency installations, or live API calls.
- Do not connect to Supabase, production databases, AI providers, GitHub, or any external service.
- Do not commit, push, merge, or deploy.
- Do not modify secrets, `.env`, or Vercel settings.
- You may add focused test source files, but **never execute them**.
- Every report must state: **Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.**
- Perform bounded inspection only. Do not scan or summarize the entire codebase.
- Do not spend tokens repeatedly debugging unavailable tools or attempting prohibited verification.

## 2. Initial inspection — bounded

First list the ZIP contents. Then read:
- `FORMA_PROJECT_STATE.md`
- `MILESTONE_2C3_TO_2C4_HANDOFF.md`
- `docs/ADMIN_API.md`
- `docs/ROLES_AND_ADMIN.md` if present
- The latest `LOCAL_VERIFICATION_CHECKLIST.md` section relevant to 2C-3, if needed

Inspect only the code directly needed for this feature:
- Security configuration and authentication conventions.
- `CurrentUser` and current-role resolution.
- User entity/repository and user-ID locking convention.
- Existing pagination response/DTO conventions (including `SubscriptionDtos.PageOf`, if present).
- Existing exception handling and `ErrorResponse`.
- `AdminQueryRepository.users(...)` only if needed for safe requester identity projection.
- Any existing generic audit facility. Do not mistake subscription-specific `SubscriptionAudit` for a general audit system.
- Latest migration filename/number and schema conventions.

Reuse the project's actual package structure, naming, validation, transaction, pagination, and security conventions. Do not duplicate infrastructure.

Verify the latest migration in the ZIP before choosing the next migration number. Do not assume it is `007` without checking.

## 3. User-facing ticket features

### 3.1 Create ticket

An authenticated user can create a support ticket with:
- `subject` — required, bounded length.
- `category` — required value from a fixed backend enum.
- `firstMessage` — required, bounded length.
- Optional client-generated idempotency identifier, only if it fits existing project conventions.

The server derives the requester/user ID from `CurrentUser.id()`. Never accept a user ID, role, plan, status, assignee, or author side from the request body.

The first message must be stored as the first public message in the ticket thread; avoid duplicating it in a separate free-text ticket field unless an existing convention requires that.

Set and enforce a reasonable per-user cap on simultaneously open tickets (for example, 5). The cap must be concurrency-safe, not merely a count-then-insert race. Reuse the existing user-row locking convention from 2C-3 where appropriate. Document the chosen cap and which statuses count as open.

Protect against accidental duplicate ticket creation on client retries. Reuse an existing idempotency convention if the project has one. Otherwise implement a small, documented, per-user idempotency mechanism; do not build a generic framework.

### 3.2 User ticket operations

Users can:
- List only their own tickets, paginated.
- Retrieve only their own ticket details.
- Retrieve paginated messages for their own ticket.
- Send a public message to their own ticket while it is not closed.
- Close their own ticket, subject to the documented transition rules.
- Mark their own ticket as read.
- Retrieve their total unread support-message count.

Use consistent ownership checks. For another user's ticket ID, return the project's safe not-found behavior (normally 404), not ticket data or ownership clues.

No attachments in this milestone. Messages and subjects are plain text. Document that Flutter must render these values as text, not HTML.

### 3.3 Fixed categories

Create a small, useful enum appropriate for a fitness application, for example:
- ACCOUNT
- SUBSCRIPTION
- WORKOUT
- NUTRITION
- AI_COACH
- BUG_REPORT
- OTHER

You may adjust names to match existing domain conventions, but keep the category set fixed and document every value. Do not let clients create arbitrary categories.

## 4. Ticket statuses and transition rules

Use one explicit status model and enforce it server-side. Recommended statuses:
- `OPEN`
- `IN_PROGRESS`
- `RESOLVED`
- `CLOSED`

Use this transition policy unless the existing project has a strong documented reason to differ:

| Actor | From | To | Allowed |
|---|---|---|---|
| ADMIN | OPEN | IN_PROGRESS | Yes |
| ADMIN | OPEN | RESOLVED | Yes |
| ADMIN | IN_PROGRESS | RESOLVED | Yes |
| ADMIN | RESOLVED | IN_PROGRESS | Yes, explicit reopen by admin |
| USER | OPEN | CLOSED | Yes |
| USER | IN_PROGRESS | CLOSED | Yes |
| USER | RESOLVED | CLOSED | Yes |
| Any actor | CLOSED | Any other status | No |

Additional rules:
- A closed ticket is terminal; no re-opening a `CLOSED` ticket.
- Only ADMIN can move a ticket to `IN_PROGRESS` or `RESOLVED`.
- Only the owning user or ADMIN can close a ticket, but user access must still be ownership checked.
- Do not silently change ticket status merely because someone reads or sends a message. If you choose an automatic transition, document it and test its rules; prefer explicit status changes.
- Enforce transitions transactionally with a row lock or an equally safe conditional update, preventing concurrent conflicting status changes.

## 5. Public messages and internal admin notes

### 5.1 Public ticket messages

Each ticket has an append-only public message thread. A message stores at minimum:
- ID
- Ticket ID
- Author user ID
- Author side (`USER` or `ADMIN`), derived from the authenticated user's actual database role
- Plain-text body
- Creation timestamp

Never accept `authorUserId` or `authorSide` from clients.

Messages are append-only: do not expose edit/delete operations in this milestone.

Bound message length and request size. Use paginated retrieval with a stable order (`createdAt` plus unique ID as a tie-breaker). Enforce a maximum page size. Reuse the current project's page response convention.

Users can message only their own tickets. Admins can message any ticket not in `CLOSED` state. If a support policy allows admin replies to closed tickets, do not implement that without documenting the explicit transition/exception; default is to reject messages on closed tickets.

### 5.2 Internal admin notes

Admins need private notes on a ticket. These notes must:
- Be stored separately from public messages, or otherwise be structurally impossible to leak through user-facing DTOs.
- Be readable and writable only by ADMIN.
- Never appear in user ticket details, message pages, unread counts, or user DTOs.
- Be plain text, append-only, and length-bounded.

Do not reuse the public message table with a loosely filtered `internal=true` flag unless the DTO/query boundaries make accidental disclosure demonstrably impossible. Prefer a separate table/entity for internal notes.

## 6. Admin support operations

All routes under `/api/admin/**` must be ADMIN-only using the existing `SecurityConfig` and actual role conventions.

Admins can:
- List tickets with bounded pagination and optional filters:
  - status
  - category
  - requester user ID
  - creation date range
  - unread by admin
  - assigned/unassigned, if assignment is implemented
- Retrieve a ticket and its safe requester identity.
- Retrieve public messages.
- Reply with a public message.
- Change ticket status using the transition table.
- Optionally assign/unassign an admin if this fits the current user/role model cleanly. Keep assignment optional; do not build a complex workload-routing system.
- Read/write internal admin notes.
- Mark a ticket as read by the admin side.
- Retrieve support summary counts.

Safe requester identity may include only fields needed for support (for example, user ID, display name/username, email, account-created date). Never expose password hashes, JWTs, refresh tokens, private health/fitness data, or unrelated profile data.

If assignment is implemented, only valid ADMIN users may be assignees. Assignment and status changes should be recorded in a support-specific audit/event history unless the inspected code contains a genuinely generic audit system. Do not insert support events into `SubscriptionAudit`.

## 7. Read tracking and counts

Implement per-side read tracking. A robust minimal approach is to store timestamps on the ticket, such as:
- `userLastReadAt`
- `adminLastReadAt`
- `lastUserMessageAt`
- `lastAdminMessageAt`

Or use an equivalent design that correctly tracks unread public messages for each side. Internal admin notes must not affect user unread state.

Provide explicit mark-as-read endpoints or an equally clear mechanism. Avoid hidden GET side effects unless required by a strong existing convention.

Provide:
- User unread ticket/message count endpoint.
- Admin support summary endpoint with database-computed counts, including at least:
  - open tickets
  - unassigned tickets (if assignment exists)
  - tickets awaiting admin response

Define “awaiting admin response” precisely (for example, a newer user public message than the latest admin public reply, or a new ticket with no admin reply). Compute counts in SQL/database queries; do not load every ticket into application memory.

## 8. API routes and documentation

Choose final routes consistent with the existing project. The following is a suggested shape, not permission to create duplicate route styles:

### User routes
- `POST /api/support/tickets`
- `GET /api/support/tickets`
- `GET /api/support/tickets/{ticketId}`
- `GET /api/support/tickets/{ticketId}/messages`
- `POST /api/support/tickets/{ticketId}/messages`
- `POST /api/support/tickets/{ticketId}/close`
- `POST /api/support/tickets/{ticketId}/read`
- `GET /api/support/unread-count`

### Admin routes
- `GET /api/admin/support/tickets`
- `GET /api/admin/support/tickets/{ticketId}`
- `GET /api/admin/support/tickets/{ticketId}/messages`
- `POST /api/admin/support/tickets/{ticketId}/messages`
- `PATCH /api/admin/support/tickets/{ticketId}/status`
- Optional assignment route, if implemented.
- Admin-only internal-note read/create routes.
- Admin mark-as-read route.
- `GET /api/admin/support/summary`

Create `docs/SUPPORT_API.md` documenting the **exact implemented routes**, not assumed routes. Include:
- HTTP methods and paths
- Authentication and role requirements
- Request/response JSON examples
- Query parameters and pagination rules
- Ticket categories and statuses
- The status transition table
- Unread/read behavior and summary-count definitions
- Validation limits
- Error responses/status codes
- Plain-text rendering requirements
- Which endpoints Flutter should poll (no push notifications in this milestone)

Do not implement FAQ endpoints or write `docs/FAQ_API.md` in this milestone.

## 9. Database and migration

Create the next migration after the latest migration actually present in the ZIP. It may be `007`, but verify first.

Never modify an old migration.

Use real, consistent table and column names. Include appropriate:
- Foreign keys
- NOT NULL constraints
- CHECK constraints for status/category values
- Indexes that support ticket listing, message pagination, user ownership, unread queries, and any admin filters
- Unique idempotency constraint if you implement request idempotency

Keep SQL migration and entity mappings consistent. Do not rely on Hibernate `ddl-auto=update` to define the required schema; the migration must stand independently.

Use PostgreSQL-compatible SQL and follow the existing migration format exactly.

## 10. Security, abuse resistance, and tests

- `/api/support/**` requires authentication.
- `/api/admin/support/**` requires ADMIN.
- Every user ticket/message/note route must enforce ownership.
- Derive user identity and author role from the authenticated principal and DB role.
- Never accept status, assignee, author side, or user ID as user-controlled privileged fields.
- Register every newly added request DTO in `RequestDtosHaveNoPrivilegeFieldsTest` where appropriate.
- Keep errors safe; do not leak ticket existence or another user's identity through 4xx responses.
- Bound subject/message/note lengths and page sizes.
- Keep DB operations short and transactional. Do not hold DB transactions across external calls.
- Add focused test source files for key rules, but do not execute tests.

Important test scenarios to cover in source:
1. User A cannot view, list messages for, close, mark-read, or post to User B's ticket.
2. A normal user cannot access admin support routes or internal notes.
3. A user-created ticket has a server-derived requester and USER first-message author side.
4. A user cannot set status, assignment, role, or another user ID via request JSON.
5. Ticket status transitions follow the table and CLOSED is terminal.
6. Concurrent requests cannot exceed the per-user open-ticket cap.
7. Duplicate client retries do not create duplicate tickets when idempotency is supported.
8. Internal notes never appear in user API responses or unread counters.
9. Read markers correctly change user/admin unread counts.
10. Pagination has stable ordering and enforces the maximum page size.
11. Admin requester DTOs never expose password hashes, tokens, or private health data.

## 11. Deliverables

Return all of the following:

1. **`Forma_Backend_Milestone_2C4A_Source.zip`**
   - Complete project, not only `src/`.
   - Include Maven files, Docker files, `vercel.json`, migrations, docs, `.env.example`, and test sources.
   - Exclude `.env`, secrets, `.git`, `target`, caches, and build artifacts.

2. **`MILESTONE_2C4A_REPORT.md`**
   - Implemented features
   - Files created/modified
   - Exact API contract summary
   - Database/migration details
   - Status and read-tracking decisions
   - Security and concurrency decisions
   - Risks/limitations
   - Explicit verification status

3. Updated **`FORMA_PROJECT_STATE.md`**.

4. **`MILESTONE_2C4A_TO_2C4B_HANDOFF.md`** describing what 2C-4B needs to know, including existing FAQ-adjacent conventions only if relevant, and confirming that FAQ and redemption codes have not been implemented.

5. Updated **`LOCAL_VERIFICATION_CHECKLIST.md`** with manual scenarios for support tickets, messages, authorization, transitions, unread counts, concurrency, and internal-note privacy.

6. Update any existing API index/overview only if the project already has one and the change is small. Do not attempt the final whole-project Flutter guide or OpenAPI specification in this milestone.

If the user already has a `FORMA_MILESTONE_2C4B_PROMPT.md`, do not generate another 2C-4B prompt.

## 12. Final restrictions and honest reporting

Do not start 2C-4B or 2C-5.

Do not claim compilation, test success, SQL execution, or deployment.

The report must state exactly:

**Build, tests, SQL execution and runtime: NOT RUN — explicitly skipped at the user's request.**

If any part cannot be completed safely within scope, stop at a coherent checkpoint and clearly list what remains. Do not silently omit required features.
