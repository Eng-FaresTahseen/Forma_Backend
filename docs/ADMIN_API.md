# Admin dashboard, analytics, user management and manual Forma Pro (Milestone 2C-3)

Status: implemented, **not compiled, not run** (`NOT RUN - explicitly skipped at the user's request`). Migration: `db/migrations/006_admin_subscriptions.sql`.

See also `docs/SUPPORT_API.md` for the support-ticket routes under `/api/admin/support/**` (Milestone 2C-4A).

## Conventions
- Every `/api/admin/**` route is ADMIN-only through `SecurityConfig` (2C-2): no/invalid token -> 401, USER -> 403. No per-route role code was added.
- `/api/subscription-requests/**` needs a valid token (any role); the owner is always the token subject.
- Errors keep the standard shape `{"status","error","message","errors"?,"timestamp"}`: 400 validation, 401, 403, 404, 409 state conflict.
- Timestamps are ISO-8601 UTC instants. Dates (`from`, `to`, `registeredFrom`, `registeredTo`) are `YYYY-MM-DD`, inclusive, UTC.
- Internal plans stay `FREE` / `PREMIUM` ("Forma Free" / "Forma Pro" are client labels). **No payments exist**; there is no payment code.

## Product rules (single source of truth = `users.subscription_plan` + `users.subscription_expires_at`)
- Effective plan = `User.getEffectivePlan()` (unchanged): stored PREMIUM with no expiry or a future expiry = PREMIUM, otherwise FREE. An expired Premium therefore behaves as FREE automatically; nothing flips it.
- `subscriptionState`: `ACTIVE` (stored PREMIUM and not expired), `EXPIRED` (stored PREMIUM, expiry passed), `NONE` (no stored PREMIUM).
- The only writer is `SubscriptionService` through `User.grantPremium(expiry)` / `User.revokePremium()`. No request DTO maps onto the entity; `RequestDtosHaveNoPrivilegeFieldsTest` now also covers `CreateRequest`. Profile/onboarding DTOs were inspected: they carry no plan/role/expiry property.
- Expiry input (approve / activate / extend): send **exactly one** of `expiresAt` (ISO instant, must be in the future, at most ~5 years ahead) or `durationDays` (1..1095). Approve/EXTEND with `durationDays` add to the current expiry while Premium is active, otherwise to now. Approve/EXTEND with `expiresAt` must not shorten an active subscription (409; use ACTIVATE). Approve/EXTEND with `durationDays` on a Premium that has no expiry (legacy) -> 409 (send `expiresAt`). New grants always have an expiry.
- ACTIVATE sets Premium until the given date counted from now (replaces whatever was there). DEACTIVATE clears plan and expiry (user is FREE immediately; history stays in `subscription_audit`).
- Concurrency: approve/reject/cancel lock the request row (`SELECT ... FOR UPDATE`), approve then locks the user row; direct changes lock the user row. The loser of a race sees the new state and gets 409. A second approve/reject of a decided request is 409 and writes nothing.
- An admin cannot approve/reject their own request (403).

## A. Dashboard and analytics (all ADMIN-only, all GET)

### `GET /api/admin/dashboard/summary?days=30`  (`days` 1..366, default 30)
Response: `generatedAt`, `range{from,to,days}`, `users{total,free,premiumActive,premiumExpired,premiumWithoutExpiry,premiumExpiringIn7Days,admins,registeredInRange}`,
`ai{attempts,successfulAttempts,failedAttempts,textAttempts,visionAttempts,providerRateLimitedAttempts,distinctUsers}`, `coachMessages{totalUsed,usersWhoUsedIt}`, `foodImageAnalyses{totalUsed,usersWhoUsedIt}`, `pendingSubscriptionRequests`, `notAvailable[]` (human-readable list of what is not stored).
`free` = total - premiumActive (an expired Premium counts as free).

### `GET /api/admin/analytics/ai`
Query (all optional): `from`, `to` (default last 30 days, max 366 days, `to` not in the future), `provider` (GROQ|OPENROUTER|GEMINI), `model`, `plan` (FREE|PREMIUM), `feature`, `capability` (TEXT|VISION), `success` (true|false), `failureKind` (RATE_LIMITED|AUTH|TRANSIENT|BAD_REQUEST|BLOCKED|INVALID_RESPONSE). Free-text filters must match `[A-Za-z0-9_.:/-]{1,120}` and are bound parameters.
Response: `range`, `filters` (echo), `totals`, `byProvider`, `byModel` (`key`=provider, `key2`=model), `byPlan`, `byFeature`, `byCapability`, `byFailureKind` (`NONE` = successful attempts), `daily` (`key`=UTC day), `notes[]`. Each row: `attempts, successfulAttempts, failedAttempts, inputTokens, outputTokens, avgLatencyMs, avgSuccessLatencyMs`. Group lists are capped at 100 rows.

### `GET /api/admin/analytics/registrations?from&to&granularity=day|week|month`
Default last 30 days, `granularity` default `day`. Max range: day 366 days, week 1830, month 3660. Response: `range`, `granularity`, `total`, `points[{bucketStart,registrations}]` (UTC; buckets with zero registrations are omitted; weeks start Monday).

### What is NOT available (not persisted, so not reported)
- Forma's own rate-limit hits (`RateLimitFilter` is in memory) and quota rejections. Only provider-side `RATE_LIMITED` failures exist in `ai_usage_event`.
- A true "operation" count: `ai_usage_event` is one row per provider **attempt**. Failed vs successful counts are attempts.
- Account status (active/suspended): no such field exists.
- `ai_job` (24 h retention) is not used. Prompts/answers/images are never stored or returned.

## B. User management (ADMIN-only)

### `GET /api/admin/users`
Query: `page` (0-based, <=100000, default 0), `size` (1..100, default 20), `q` (<=100 chars; case-insensitive contains on email, name, publicId; `%`/`_` escaped), `plan` (FREE|PREMIUM, effective), `subscription` (ACTIVE|EXPIRED|NONE), `role` (USER|ADMIN), `registeredFrom`, `registeredTo`, `sort` (`createdAt` default | `name` | `email` | `subscriptionExpiresAt`), `dir` (`desc` default | `asc`). Ties are broken by `id`.
Response: `{items:[{id,publicId,name,email,role,plan,subscriptionState,subscriptionExpiresAt,createdAt}],page,size,totalItems,totalPages,sort,dir}`.

### `GET /api/admin/users/{userId}`
`{user:{...as above}, recentSubscriptionChanges:[{id,action,actorId,previousPlan,previousExpiresAt,newPlan,newExpiresAt,requestId,note,createdAt}]}` (last 10). 404 unknown user.

### `GET /api/admin/users/{userId}/usage?days=30`
`{userId,range,ai{...counts},inputTokens,outputTokens,avgLatencyMs,aiByFeature[],coachMessages{totalUsed,...},foodImageAnalyses{totalUsed,...},notes[]}`. Quota totals sum `coach_usage.message_count` / `image_usage.usage_count` by `usage_date` (coach.quota-timezone).

### `PUT /api/admin/users/{userId}/subscription`
Body `{"action":"ACTIVATE|EXTEND|DEACTIVATE","expiresAt":"2027-01-31T00:00:00Z" | "durationDays":30,"note":"optional <=500"}`.
- ACTIVATE: exactly one of expiresAt/durationDays. EXTEND: same, user must have stored PREMIUM (else 409). DEACTIVATE: no expiry fields, user must have stored PREMIUM (else 409).
Response `{"user":{id,publicId,name,email,plan,subscriptionState,subscriptionExpiresAt}}`. Always writes a `subscription_audit` row (actor = the calling admin).

## C. Forma Pro requests

### User (`/api/subscription-requests`, any signed-in user)
- `POST /api/subscription-requests` body `{"message":"optional <=500"}` (body may be empty). 201 `MyRequestView`. 409 if the user already has a PENDING request. The plan is always PREMIUM; there is no field to choose another plan or user.
- `GET /api/subscription-requests?page&size` (size <=50, newest first) -> `{items,page,size,totalItems,totalPages}` of own requests only.
- `GET /api/subscription-requests/{requestId}` -> own request, else 404 (another user's id is indistinguishable from unknown).
- `POST /api/subscription-requests/{requestId}/cancel` -> CANCELLED (only own PENDING; 404 otherwise-not-yours; 409 if already decided).
`MyRequestView`: `{id,requestedPlan,status,message,createdAt,updatedAt,reviewedAt,decisionNote,grantedUntil}` (no reviewer identity).

### Admin (`/api/admin/subscription-requests`)
- `GET ?status=PENDING|APPROVED|REJECTED|CANCELLED&userId=<uuid>&page&size` (size <=100, newest first). Item: request fields + `reviewedBy` + `user{id,publicId,name,email,plan,subscriptionState,subscriptionExpiresAt}`.
- `GET /{requestId}`.
- `POST /{requestId}/approve` body `{"expiresAt"|"durationDays","note"?}` -> status APPROVED, user PREMIUM until the new expiry, audit `REQUEST_APPROVED`.
- `POST /{requestId}/reject` body `{"note"?}` (may be empty) -> REJECTED; plan untouched; no audit row (the decision is on the request).
Status transitions: `PENDING -> APPROVED | REJECTED | CANCELLED`; every other state is final. Repeating a decision = 409.

## Database (migration 006)
- `subscription_request` (+ CHECK status/plan, FK to users ON DELETE CASCADE, **partial unique index `uk_subreq_one_pending`** (user_id) WHERE status='PENDING', indexes by user/status).
- `subscription_audit` (append-only; no FKs; CHECK on action).
- `idx_users_created_at` (registration charts / list sorting).
Hibernate `ddl-auto=update` creates both tables from the entities, but **only the script adds the partial unique index, constraints and FK**. Run it on every environment; until then the one-pending rule rests on the service-level user-row lock (still race-safe within and across instances, because the lock is a DB row lock).

## FAQ and redemption codes (Milestone 2C-4B)
Admin FAQ routes (`/api/admin/faq`) and one-time Forma Pro code routes (`/api/admin/redemption-codes`), plus the user routes `GET /api/faq` and `POST /api/redemption-codes/redeem`, are specified in `docs/FAQ_AND_REDEMPTION_API.md`. Redeeming a code writes a `subscription_audit` row with action `CODE_REDEEMED` (migration 008 extends the CHECK from 006).
