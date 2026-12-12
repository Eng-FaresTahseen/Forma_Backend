# FAQ and one-time Forma Pro redemption codes (Milestone 2C-4B)

Status: implemented, **not compiled, not run**. Build, tests, SQL execution and runtime: **NOT RUN — explicitly skipped at the user's request.**
Migration: `db/migrations/008_faq_and_redemption_codes.sql`. Not in this milestone: application updates (2C-5), payments, Flutter UI, the consolidated Flutter API guide.

## Conventions
- Error shape (unchanged): `{"status","error","message","errors"?,"timestamp"}`. Timestamps are ISO-8601 UTC instants. Pages: `{"items","page","size","totalItems","totalPages"}`, 0-based `page` (0..100000).
- Every route needs a valid access token (no token → 401). `/api/admin/**` is ADMIN-only through `SecurityConfig` (USER → 403); each admin service method also re-checks the caller's role in the database.
- **Plain text only** (FAQ question/answer, code label): stored and returned as sent (trimmed). The server never produces HTML; **Flutter must render these as plain `Text`, never as HTML/Markdown.** Newline, CR and tab are allowed; NUL and other control characters → 400.
- Unknown JSON properties are ignored (`@JsonIgnoreProperties(ignoreUnknown = true)`); no request body carries a user id, role, plan or expiry.

---
## 1. FAQ

Categories (fixed set, stable keys): `GENERAL, ACCOUNT, SUBSCRIPTION, WORKOUT, NUTRITION, AI_COACH, PRIVACY, OTHER`. Any other value → 400. **No FAQ content is seeded**: the table starts empty and admins create every entry.

### Visibility
| Caller | Sees |
|---|---|
| Signed-in user | `GET /api/faq` → **active entries only**, no admin identity, no timestamps, no `active` flag |
| ADMIN | `GET /api/admin/faq` → active **and** inactive entries with `active`, timestamps, `createdBy`/`updatedBy` |

An inactive entry is invisible to users on every route (there is no user "get by id" route).

### `GET /api/faq?category=ACCOUNT&page=0&size=100` (any signed-in user)
`category`, `page`, `size` optional. Default size 100, max 200 (`size` 0 or >200 → 400). Order: `displayOrder` ascending, then oldest first, then id (stable).
Item: `{"id":"<uuid>","question":"…","answer":"…","category":"ACCOUNT","displayOrder":10}`.

### Admin (`/api/admin/faq`)
- `GET /api/admin/faq?active=true|false&category=…&page&size` → page of `AdminFaqView` (same order and limits).
- `GET /api/admin/faq/{id}` → `AdminFaqView` (404 `We could not find that FAQ entry.`).
- `POST /api/admin/faq` → **201** `AdminFaqView`. Body `{"question":"…","answer":"…","category":"GENERAL","displayOrder":0,"active":true}`; `displayOrder` (default 0) and `active` (default **true**) are optional.
- `PUT /api/admin/faq/{id}` → `AdminFaqView`. Full replacement of `question, answer, category, displayOrder` (all required). Does not change `active`.
- `PATCH /api/admin/faq/{id}/active` body `{"active":false}` → `AdminFaqView`. Idempotent (same value = no write).

`AdminFaqView`: `{"id","question","answer","category","displayOrder","active","createdAt","updatedAt","createdBy","updatedBy"}`.

Validation (400 otherwise): `question` 1–300 characters, `answer` 1–4000 (counted after trimming; blank rejected), `category` required, `displayOrder` 0–100000. Concurrent edits of one entry: last write wins.

---
## 2. One-time Forma Pro redemption codes

### Code format and storage
- Generated with `SecureRandom`: `FORMA-XXXX-XXXX-XXXX-XXXX` = 16 characters of Crockford base32 (`0-9 A-Z` without `I L O U`) = **80 bits of entropy**.
- **Normalisation** (user input, and the generated code before hashing): trim → upper-case → remove hyphens and whitespace → drop an optional leading `FORMA` → map `O→0`, `I→1`, `L→1` → require exactly 16 alphabet characters. So `forma abcd-2345-efgh-6789`, `FORMA-ABCD-2345-EFGH-6789` and `ABCD2345EFGH6789` are the same code. Underscores and other punctuation are **not** separators.
- Only `SHA-256("forma-pro-code-v1:" + canonical16)` (64 lower-case hex) is stored, in a column with a **UNIQUE constraint** (`uk_redcode_hash`). A plain hash is appropriate because the input is 80 random bits, not a human-chosen secret; no pepper/secret and no new environment variable are needed. The raw code and the hash are **never logged, never returned again, never put in the audit row**.
- The raw code appears **once**, in the create response (`Cache-Control: no-store`). If an admin loses it, revoke the code and create a new one.

### Lifecycle
`ACTIVE → REDEEMED` (user) or `ACTIVE → REVOKED` (admin); both are final. **`EXPIRED` is derived, not stored:** an `ACTIVE` code whose `redeemBefore` is not after "now". API `status` values: `ACTIVE | EXPIRED | REDEEMED | REVOKED`.

Limits: `durationDays` 1–1095 (same maximum as the admin subscription tools); `redeemBefore` optional, must be in the future and at most ~5 years (1826 days) ahead; `label` optional ≤120 characters (internal note, plain text, never shown to users).

### Admin (`/api/admin/redemption-codes`)
- `POST /api/admin/redemption-codes` → **201**, `Cache-Control: no-store`.
  Body `{"durationDays":30,"redeemBefore":"2027-03-01T00:00:00Z","label":"Beta testers batch 1"}` (`redeemBefore`, `label` optional).
  Response `{"code":"FORMA-7K3M-QX9D-2HTV-R4NC","details":{…CodeView…}}`. **The only response that ever contains a code.** Not idempotent via `Idempotency-Key` on purpose (that facility would persist the response, i.e. the raw code); each call creates a new code. Errors: 400 (validation), 403.
- `GET /api/admin/redemption-codes?status=ACTIVE|EXPIRED|REDEEMED|REVOKED&page&size` → page of `CodeView`, newest first (default size 20, max 100). `status` is case-insensitive; omitted = all. `ACTIVE` = usable now; `EXPIRED` = unused but past `redeemBefore`.
- `GET /api/admin/redemption-codes/{id}` → `CodeView` (404 `We could not find that code.`).
- `POST /api/admin/redemption-codes/{id}/revoke` (no body) → `CodeView` with `REVOKED`. Allowed for any unused code (including an expired one). `REDEEMED` → **409** `This code was already redeemed and cannot be revoked.`; already `REVOKED` → **409**; unknown → 404.

`CodeView`: `{"id","label","durationDays","redeemBefore","status","createdAt","createdBy","redeemedAt","redeemedBy","revokedAt","revokedBy"}`. No code, no hash.

### User: `POST /api/redemption-codes/redeem` (any signed-in user)
Request — **only the code**:
```json
{"code":"FORMA-XXXX-XXXX-XXXX-XXXX"}
```
The user is always the authenticated token subject (`CurrentUser.id()`); user id, role, plan, expiry and duration in the body are ignored (the duration belongs to the stored code).

Success **200** (`Cache-Control: no-store`):
```json
{"plan":"PREMIUM","expiresAt":"2027-01-11T10:00:00Z","grantedDays":30,"extended":false}
```
- `expiresAt` = resulting Forma Pro expiry. `extended` = true when the user already had active Pro and the time was added to it.

**Duration behaviour**
- No active Pro (free, or Pro already expired) → `now + durationDays`.
- Active Pro with a future expiry → `existingExpiry + durationDays` (never shortens).
- Active Pro **without** an expiry date, or a result more than ~5 years ahead → **409** (`Your Forma Pro does not have an end date, so this code was not used.` / `This code would extend your Forma Pro beyond the maximum of about 5 years, so it was not used.`). The code is **not consumed** (the whole transaction rolls back).

**Errors**
| Status | When | Message |
|---|---|---|
| 400 | body missing/blank `code`, code longer than 64 chars, malformed, unknown, already redeemed, revoked, or past `redeemBefore` | all invalid-code cases use **one identical message**: `This code is not valid. Please check it and try again.` (blank/too long: `code is required.` / `That code is not valid.`) |
| 401 | no/invalid token, or the account no longer exists | |
| 409 | the two refusals above (valid code, but granting it would shorten/overflow Pro) | |
| 429 | rate limit: **5 attempts/min per user** and **20/min per IP** (every attempt counts, valid or not) | `Too many attempts. Please wait a moment.` |

Used, revoked, expired, unknown and malformed codes are deliberately indistinguishable, so the API cannot be used to learn which codes exist. If a redeem request fails with a network error the client cannot tell whether it succeeded: a retry after a success is answered with the generic invalid-code error. **Gap noted:** no user-facing plan/expiry read route was found in the files inspected for this milestone (the plan is exposed to admins and drives Coach limits), so the redeem response is the only user-visible confirmation; consider a small `GET` for the user's own plan in a later milestone.

### Atomicity and concurrency (design)
`RedemptionCodeService.redeem` runs in **one transaction**:
1. `users.lockById(userId)` (row lock on the user; serialises that user's own parallel attempts, same lock as every other subscription change).
2. `SELECT … FOR UPDATE` on the code row found by hash (**row-level pessimistic lock**). Lock order is always user → code (revoke locks only the code), so no lock cycle exists.
3. Check `ACTIVE` and not past `redeemBefore`; otherwise generic 400.
4. `SubscriptionService.grantFromCode(…)` (propagation **MANDATORY**: it joins this transaction; it cannot commit on its own): computes the expiry, writes the audit row (`CODE_REDEEMED`, actor = the redeeming user, previous/new plan and expiry, note `Redemption code <code id>`; no code, no hash), and updates the plan through `User.grantPremium` (the only plan write path).
5. Mark the code `REDEEMED` with `redeemed_by` / `redeemed_at`.

Any exception rolls back code state, plan/expiry and audit row together. Two users submitting the same code at the same time serialise on the code row; the second reads it as `REDEEMED` and receives the generic 400 with **no change to their plan and no audit row**. The unique hash constraint and the CHECK `ck_redcode_state` (a REDEEMED row must carry `redeemed_at`, an ACTIVE row neither timestamp) back this up at database level.

### Audit
`subscription_audit.action` gained the value `CODE_REDEEMED` (Java enum `SubscriptionAudit.Action` + a DB CHECK recreated by migration 008). `actor_id` = the redeeming user; `request_id` stays null.

## Database (migration 008)
- `faq_entry` — CHECK category / display_order / non-blank text; FKs `created_by`, `updated_by` → `users` **ON DELETE SET NULL**; indexes `idx_faq_active_order` (partial `WHERE active`, user list), `idx_faq_order` (admin list), `idx_faq_category`.
- `pro_redemption_code` — `uk_redcode_hash` UNIQUE, CHECK hash length 64 / status / duration 1–1095 / state consistency; FKs `created_by`, `redeemed_by`, `revoked_by` → `users` ON DELETE SET NULL (history survives account deletion); indexes `idx_redcode_created`, `idx_redcode_status_created`.
- `subscription_audit`: `ck_subaudit_action` dropped and recreated with five values (only if it does not already contain `CODE_REDEEMED`); a Hibernate-generated `subscription_audit_action_check`, if present, is dropped.
Hibernate `ddl-auto=update` would create only bare tables; **run the script on every environment before using FAQ or redemption**.
