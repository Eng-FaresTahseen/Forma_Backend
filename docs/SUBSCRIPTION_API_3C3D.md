# Subscription management APIs (3C-3D)

All errors use the existing shape `{"message": "..."}` (400 validation, 401 not signed in, 403 not ADMIN, 404 unknown, 409 conflict). Instants are ISO-8601 UTC. Lists are paged: `?page=0&size=20` (user max 50, admin max 100) and return `{"items":[...],"page":0,"size":20,"totalItems":N,"totalPages":M}`, newest first.

## User (any signed-in user; always the caller's own data, no user id anywhere)
| Method + path | Returns |
|---|---|
| `GET /api/subscription` | effective plan, state, expiry, current term, entitlements |
| `GET /api/subscription/entitlements` | entitlements of the effective plan |
| `GET /api/subscription/history` | the caller's terms (past and current) |

```json
GET /api/subscription  ->  200
{ "plan":"PRO","planName":"Pro","state":"ACTIVE","active":true,"expiresAt":"2027-01-03T10:00:00Z",
  "term":{"id":"…","plan":"PRO","billingInterval":"MONTHLY","status":"ACTIVE","source":"ADMIN","startedAt":"…",
          "periodStart":"…","periodEnd":"2027-01-03T10:00:00Z","canceledAt":null,"priceAmount":149.00,"priceCurrency":"EGP"},
  "entitlements":{"plan":"PRO","planName":"Pro","enabled":true,"monthlyTotalTokens":400000,"monthlyInputTokens":null,
          "monthlyOutputTokens":null,"features":{"coach":"ENABLED","workoutPlan":"ENABLED","nutritionPlan":"ENABLED","foodImage":"LIMITED"}} }
```
`plan` is the EFFECTIVE plan (FREE once Pro has ended). `state`: `ACTIVE` | `EXPIRED` (a Pro that ended; `expiresAt` = when) | `NONE`. `expiresAt: null` with `ACTIVE` = no end date. `term` is null unless ACTIVE. Term `status`: ACTIVE | EXPIRED | CANCELED (an ended term reads EXPIRED even before the sweep ran). Entitlement token limits are monthly. The internal USD cost budget and admin ids are not exposed.

## Admin (ROLE_ADMIN; everything under `/api/admin/**`)
| Method + path | Purpose |
|---|---|
| `GET /api/admin/subscriptions?status=&plan=&userId=&q=&page=&size=` | list/search terms. `status` ACTIVE\|EXPIRED\|CANCELED, `plan` code, `userId`, `q` = text in user email/name/public id (max 100) |
| `GET /api/admin/subscriptions/{subscriptionId}` | one term + the audit rows that touched it |
| `GET /api/admin/subscriptions/users/{userId}/audit` | a user's full audit trail (paged) |
| `PUT /api/admin/users/{userId}/subscription` | existing: `ACTIVATE` / `EXTEND` / `DEACTIVATE` (= revoke/cancel). 3C-3C added optional `expectedExpiresAt` |
| `POST /api/admin/users/{userId}/subscription/activate-term` | NEW: MONTHLY/ANNUAL Pro through the central activation service (replaces an active term, kept in history) |
| `POST /api/admin/users/{userId}/subscription/change-plan` | NEW: switch plan/interval (no proration; 409 if unchanged or no active subscription) |

```json
POST /api/admin/users/{userId}/subscription/activate-term
{ "planCode":"PRO", "billingInterval":"ANNUAL", "note":"support gift" }   ->  200
{ "user":{…UserBrief…}, "termId":"…","plan":"PRO","billingInterval":"ANNUAL","periodStart":"…","periodEnd":"…",
  "priceAmount":1490.00,"priceCurrency":"EGP","extended":false,"replacedPrevious":true }
```
`planCode` must be an active Forma Pro plan, `billingInterval` MONTHLY or ANNUAL; the price and dates come from the catalogue and the server clock, never from the body. Listing item (`AdminSubscriptionView`): `id, userId, user{id,publicId,name,email,plan,subscriptionState,subscriptionExpiresAt}, plan, billingInterval, status, source, startedAt, periodStart, periodEnd, activatedAt, canceledAt, priceAmount, priceCurrency, createdAt, updatedAt`. Audit item: `id,userId,actorId,action,termId,billingInterval,previousPlan,previousExpiresAt,newPlan,newExpiresAt,priceAmount,priceCurrency,requestId,note,createdAt`; `actorId` all zeros = the automatic expiry sweep.

## Audit
No new audit table. Every change already goes through `SubscriptionLifecycleService`, which writes one `subscription_audit` row in the same transaction: administrator (`actor_id`), user, term (`term_id`), action (ACTIVATE, EXTEND, DEACTIVATE, PLAN_CHANGED, REQUEST_APPROVED, CODE_REDEEMED, EXPIRED), previous/new plan and expiry, interval and price snapshot, timestamp, optional note (admin text, max 500). Terms are never deleted or overwritten (replaced = CANCELED, ended = EXPIRED). No email, password, token or redemption code is stored.
