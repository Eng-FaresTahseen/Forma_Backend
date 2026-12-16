# Email verification (Session 1)

New accounts must confirm their email with a six-digit code before they can use the app. Existing accounts are untouched (they stay verified).

## Flow

1. `POST /api/auth/signup` creates the account with `emailVerified = false`, mails a code, and still returns the usual tokens. The response `user` now has `emailVerified`.
2. While unverified, every route except the auth routes below answers **403** `EMAIL_NOT_VERIFIED`.
3. The app asks for the code and calls `POST /api/auth/verify-email`. The same access token works on the next request.

Routes open to an unverified account: `POST /api/auth/signup|login|logout|refresh|verify-email|resend-verification`, `GET /api/auth/me`, `GET /`.

All errors use the usual body (`status`, `error`, `message`, `timestamp`) plus a stable `code`.

## POST /api/auth/verify-email  (public)

Request:
```json
{ "email": "sam@example.com", "code": "042917" }
```
`code` must be exactly 6 digits. Other fields are ignored.

Response `200`:
```json
{ "emailVerified": true, "message": "Your email has been verified." }
```

| Status | `code` | Meaning |
|---|---|---|
| 400 | `EMAIL_CODE_INVALID` | Wrong code, no pending code, already used, unknown email or already verified (all look the same) |
| 400 | `EMAIL_CODE_EXPIRED` | The code is older than the expiry. Request a new one |
| 429 | `EMAIL_CODE_ATTEMPTS_EXCEEDED` | Too many wrong codes for this code. Request a new one |
| 400 | (none) | The body is invalid, for example a 5-digit code (`errors.code`) |

## POST /api/auth/resend-verification  (public)

Request:
```json
{ "email": "sam@example.com" }
```
Response `200` (identical for unknown or already verified emails; nothing is sent for those):
```json
{
  "message": "If this account is waiting for verification, a new code has been sent.",
  "resendCooldownSeconds": 60
}
```
A new code replaces the old one, restarts the expiry and resets the wrong-attempt counter.

| Status | `code` | Meaning |
|---|---|---|
| 429 | `EMAIL_RESEND_COOLDOWN` | Asked again too soon. `Retry-After` header has the seconds |
| 429 | `EMAIL_RESEND_LIMIT` | Hourly cap reached. `Retry-After` header has the seconds |
| 503 | `EMAIL_SEND_FAILED` | The mail could not be sent. The previous code stays valid and no cooldown starts |

## Blocked response (any other route, unverified account)

`403`
```json
{ "status": 403, "error": "FORBIDDEN", "code": "EMAIL_NOT_VERIFIED", "message": "Please verify your email address to continue." }
```
Note for the Flutter client: the app treats most 4xx as "drop the queued change". Handle `EMAIL_NOT_VERIFIED` first and keep queued changes.

## Rate limits

Per client address (in memory, per instance, like the existing limiter): `verify-email` 10/min, `resend-verification` 5/min. Per account (database): wrong codes per issued code, resend cooldown, hourly send cap.

## Configuration

See `.env.example`. New variables: `MAIL_FROM`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_SMTP_AUTH`, `MAIL_SMTP_STARTTLS`, `EMAIL_VERIFICATION_CODE_PEPPER`, `EMAIL_VERIFICATION_TTL_MINUTES`, `EMAIL_VERIFICATION_MAX_ATTEMPTS`, `EMAIL_VERIFICATION_RESEND_COOLDOWN_SECONDS`, `EMAIL_VERIFICATION_MAX_SENDS_PER_HOUR`.

## Database

Run `db/migrations/022_email_verification.sql`. It adds `users.email_verified` (existing users backfilled to `TRUE`) and the `email_verification` table.

## Security notes

- Codes come from `SecureRandom`. Only `HMAC-SHA256(pepper, userId:code)` is stored. The code is never logged or returned.
- Verified or not is read from the database on every request, never from the token or the request.
- Verify and resend lock the user row, so a code cannot be consumed twice by concurrent requests.
