# Forgot password

Two public endpoints, a six-digit code sent by email, no JWT needed.

## Endpoints

### `POST /api/auth/forgot-password`
```json
{"email": "user@example.com"}
```
Always `200`:
```json
{"message": "If an account exists for this email, a password reset code has been sent.", "resendCooldownSeconds": 60}
```
The answer is identical for an unknown email, an unverified account, a cooldown / hourly-limit hit and an email delivery
failure. A code is mailed only to an existing, email-verified account.

### `POST /api/auth/reset-password`
```json
{"email": "user@example.com", "code": "123456", "newPassword": "NewSecurePassword123"}
```
`200`: `{"passwordReset": true, "message": "..."}`.
`400` + `"code": "PASSWORD_RESET_CODE_INVALID"` for **every** bad-code case (unknown email, unverified account, no code,
wrong, expired, already used, locked). One refusal on purpose: separate answers would reveal which emails have an account.
`400` with `errors` for a malformed body (code must be 6 ASCII digits; `newPassword` follows the signup rule: not blank, 8+ characters).
`429` from the rate limiter (per client address).

## Rules
| Rule | Value |
|---|---|
| Code | 6 ASCII digits from `SecureRandom`, zero padded, no locale-dependent formatting |
| Stored | only `HMAC-SHA256(PASSWORD_RESET_CODE_PEPPER, "password-reset:" + userId + ":" + code)` |
| Table | `password_reset_challenge` (not `email_verification`), one row per user |
| Expiry | 15 min (`PASSWORD_RESET_TTL_MINUTES`) |
| Wrong guesses | 5 per code (`PASSWORD_RESET_MAX_ATTEMPTS`); then locked until a new code is issued |
| Cooldown | 60 s between codes (`PASSWORD_RESET_RESEND_COOLDOWN_SECONDS`) |
| Hourly cap | 5 codes per hour per account (`PASSWORD_RESET_MAX_REQUESTS_PER_HOUR`) |
| New code | replaces the row's hash: the previous code stops working |
| Per-address limit | forgot: 5/min, reset: 10/min (`RateLimitFilter`) |

## Consistency
`resetPassword` runs in one transaction: row lock on the user (`users.lockById`), compare the HMAC, then one conditional
`UPDATE ... SET consumed_at = :now WHERE consumed_at IS NULL AND code_hash = :hash AND expires_at > :now AND failed_attempts < :max`.
Only the request that updates exactly one row goes on to hash and store the new password. A failure after the consume rolls
the consume back with the password change.

## Sessions
A successful reset revokes every live refresh token of the user (same `RefreshToken.revoke()` mechanism as refresh-token
reuse detection). Access tokens are stateless JWTs (1 h) and the project has no access-token revocation; none was added,
so an access token issued before the reset keeps working until it expires.

## Email delivery failure
The mail is handed to the provider **before** the new code is stored. If delivery fails, nothing is stored, the previous
code (if any) stays valid, no cooldown starts, the failure is logged without address, code or exception message, and the
HTTP answer is the same generic `200`. Failed deliveries are not counted against the hourly cap; the per-address rate
limiter bounds them.

## Configuration
`PASSWORD_RESET_CODE_PEPPER` is **required**: there is no fallback to `JWT_SECRET` or to the email-verification pepper, and
the application refuses to start without it. Set it in every environment (including the one that runs
`FormaApplicationTests`). Other variables are optional (see `.env.example`). Email transport is the existing one (`MAIL_*`).

## Database
Run `db/migrations/023_password_reset_challenge.sql` (idempotent, only adds a table and an index). Hibernate `ddl-auto=update`
creates the same table if the script was not run.

## Known limit
The request path for a verified account does extra work (database write, SMTP call) that an unknown email does not, so
response time can hint at existence. The per-address rate limit makes this hard to exploit at scale; a queue-based sender
would remove it and was out of scope.
