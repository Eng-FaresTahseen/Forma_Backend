# Password reset: durations and response

| Setting | Default | Meaning |
|---|---|---|
| `PASSWORD_RESET_TTL_MINUTES` | 15 | How long an emailed code is valid |
| `PASSWORD_RESET_RESEND_COOLDOWN_SECONDS` | 60 | How long before another code can be sent |

`POST /api/auth/forgot-password` with `{ "email": "sam@example.com" }` always answers:

```json
{
  "message": "If an account exists for this email, a password reset code has been sent.",
  "resendAfterSeconds": 60,
  "expiresInSeconds": 900,
  "resendCooldownSeconds": 60
}
```

- `resendAfterSeconds`: resend button countdown.
- `expiresInSeconds`: lifetime of a newly issued code. A request made during the cooldown sends nothing, so an earlier code may have less time left.
- `resendCooldownSeconds`: deprecated alias of `resendAfterSeconds`; remove once no app version reads it.

The email states the configured lifetime.
