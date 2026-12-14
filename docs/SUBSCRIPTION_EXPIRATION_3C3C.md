# Subscription expiration & renewal (3C-3C)

**Expiry sweep.** `SubscriptionExpirationJob` (`@Scheduled`, same mechanism as the AI quota reaper) finds candidates through `SubscriptionExpirationService` and calls `SubscriptionLifecycleService.expireIfDue(userId)` once per user, each in its own transaction. The decision is made AFTER the user row lock (the same lock every lifecycle operation takes), so a concurrent extend / activate / redemption or a second instance is serialised and sees the new state.

| Found under the lock | Effect |
|---|---|
| ACTIVE term with `end <= now` (UTC instants) | term -> EXPIRED (recorded end kept) |
| stored Pro with `expires_at <= now` | `users.subscription_plan / _expires_at` cleared = FREE (no FREE row/term exists, so none is duplicated) |
| both / either | exactly one `subscription_audit` row, action `EXPIRED`, actor = all-zero system id |
| nothing due | no write at all (idempotent) |
| term without an end | never expires |
| still-valid term next to an ended user row | left alone, warning logged (records disagree; the next lifecycle operation repairs it) |
| ended term next to a user row that still grants Pro | term closed, user row kept |

Entitlements are unchanged: every reader uses `User.getEffectivePlan()`, which already treats an expired plan as FREE the instant `expires_at` passes. The sweep keeps stored data and admin views in step; a delayed or stopped sweep never grants anything.

**Config** (`application.properties`, env override): `subscription.expiration.enabled` (true), `.interval-ms` (60000), `.initial-delay-ms` (15000), `.batch` (100), `.max-passes` (10).

**Migration 020**: allows audit action `EXPIRED`; partial index `idx_users_pro_expiry`. No data changed.

**Renewal** (no payments exist; nothing is charged or simulated). All routes are the existing admin-authorised ones and go through `grantOrExtend` / `extend` / `activate`:
- Before the end: EXTEND, request approval, code redemption extend the same term from its current end (no lost time).
- After the end: ACTIVATE, approval, redemption start a new term from now; the old term stays EXPIRED in history. EXTEND on an expired subscription is a 409 (use ACTIVATE).
- PURCHASE / LEGACY sources and inactive plans (MAX) are still refused.
- **Duplicate guard**: admin EXTEND accepts optional `expectedExpiresAt` (the expiry the admin saw). If it no longer matches the stored expiry (ms precision) the call is a 409 and nothing changes. Without it the contract is unchanged, so an EXTEND by `durationDays` that is sent twice adds time twice. Approval and redemption were already single-use (request status, code state).
