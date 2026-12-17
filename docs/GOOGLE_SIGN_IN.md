# Google Sign-In

## Request
`POST /api/auth/google` (public, 10 requests per minute per IP, per server instance)

```json
{ "idToken": "<Google ID Token>" }
```

## Response `200` (same shape as login, for new and returning users)
```json
{
  "user": {
    "id": "7f9c2b1e-4d3a-4c55-9a1e-2b6f0d8e1a42",
    "publicId": "04821734",
    "name": "Sam Ali",
    "email": "sam@example.com",
    "createdAt": "2026-12-17T10:00:00Z",
    "emailVerified": true
  },
  "accessToken": "<jwt>",
  "refreshToken": "<opaque>",
  "tokenType": "Bearer",
  "expiresIn": 3600,
  "refreshExpiresIn": 7776000
}
```

## Errors
| HTTP | `code` | Meaning |
|---|---|---|
| 400 | | `idToken` missing, blank or over 4096 characters |
| 401 | `GOOGLE_TOKEN_INVALID` | Bad signature, issuer, audience, expiry or claims, or unverified email |
| 409 | `GOOGLE_ACCOUNT_CONFLICT` | The email belongs to an account not linked to this Google account |
| 429 | | Rate limit; see `Retry-After` |
| 503 | `GOOGLE_SIGN_IN_UNAVAILABLE` | No client ID configured, or Google's keys could not be fetched |

The app must not treat the 401 from this route as an expired session (no refresh and retry).

## Rules
- Users are identified by Google's `sub`. A matching email never links accounts; linking needs a separate authenticated flow (not built).
- New accounts are USER, FREE, email verified, with no password. Password login is refused for them.
- "Forgot password" works for them (the email is verified) and, when used, adds a password to the account.

## Configuration
`GOOGLE_OAUTH_CLIENT_IDS`: comma-separated allowed audiences. Set it in Vercel for Preview and Production, then redeploy.

In Google Cloud Console create:
1. A **Web application** OAuth client. Its ID is Flutter's `serverClientId`, and must be in `GOOGLE_OAUTH_CLIENT_IDS`.
2. An **Android** client (package name + SHA-1 of debug, release and Play signing keys). It registers the app; its ID is not the token audience when `serverClientId` is set.
3. An **iOS** client (bundle ID). Add its ID to the list only if tokens arrive with it as audience (no `serverClientId`).

## Flutter (google_sign_in 7.x)
```dart
await GoogleSignIn.instance.initialize(serverClientId: '<WEB_CLIENT_ID>');
final account = await GoogleSignIn.instance.authenticate();
final idToken = account.authentication.idToken;

final res = await http.post(
  Uri.parse('$baseUrl/api/auth/google'),
  headers: {'Content-Type': 'application/json'},
  body: jsonEncode({'idToken': idToken}),
);
```
Flutter web obtains the token through Google's rendered button instead of `authenticate()`.
