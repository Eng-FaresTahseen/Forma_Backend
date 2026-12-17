# Forma deployment and troubleshooting notes

This file documents the production settings used by the current Spring source. It does not contain secrets. Set values in **Vercel → Project → Settings → Environment Variables → Production**, then redeploy the same project.

## 1. Required production configuration

| Variable | Required | Notes |
|---|---|---|
| `DATABASE_URL` | Yes | Must be a JDBC PostgreSQL URL beginning with `jdbc:postgresql://`. The database must be reachable from the deployed app. |
| `JWT_SECRET` | Yes | Base64-encoded secret accepted by JJWT HS256 (at least 32 decoded bytes). Keep the existing production value when valid; rotating it invalidates existing JWT access-token verification. |
| `GROQ_API`, `GEMINI_API`, `OPENROUTER_API` | At least one provider key for text AI | Keys are server-only. A provider without a key is skipped. |
| `AI_BUDGET_DAILY_USD` | Yes for paid provider calls in `ENFORCE` mode | Operator-selected overall daily ceiling, in USD. |
| `AI_BUDGET_MONTHLY_USD` | Yes for paid provider calls in `ENFORCE` mode | Operator-selected overall monthly ceiling, in USD. |
| `PASSWORD_RESET_CODE_PEPPER` | Recommended for password reset | Dedicated random secret, not `JWT_SECRET` and not `EMAIL_VERIFICATION_CODE_PEPPER`. If absent, password-reset is disabled but the rest of the API can start. |

Do not paste actual keys, database URLs, JWT secrets, or pepper values into chat, source control, build logs, or issue reports. Do not use the placeholder values from `.env.example` in production.

### AI budget behaviour (important for HTTP 503)

`AI_BUDGET_MODE` defaults to `ENFORCE`. In this mode, if either overall ceiling is blank, all non-zero-cost/paid provider attempts are denied with `NOT_CONFIGURED`. The coach layer maps this to HTTP 503. This is deliberate fail-closed protection, not a transient AI provider outage.

Set both overall ceilings to amounts you explicitly approve for the business. No default dollar limits are inserted here because only the operator can choose the acceptable spending risk. Optional provider-level ceilings can also be set with:

- `AI_BUDGET_GROQ_DAILY_USD` / `AI_BUDGET_GROQ_MONTHLY_USD`
- `AI_BUDGET_GEMINI_DAILY_USD` / `AI_BUDGET_GEMINI_MONTHLY_USD`
- `AI_BUDGET_OPENROUTER_DAILY_USD` / `AI_BUDGET_OPENROUTER_MONTHLY_USD`

Leave `AI_BUDGET_MODE=ENFORCE`; do not switch to `DEV_UNLIMITED` just to hide 503 responses. An explicitly zero-priced model can be admitted without a spend reservation, but provider keys, model availability, rate limits, and routing still apply.

### AI provider routes

The built-in Groq text defaults are now:

- Free text route: `openai/gpt-oss-20b`
- Pro text route: `openai/gpt-oss-120b`

Groq officially shut down `llama-3.1-8b-instant` and `llama-3.3-70b-versatile` for free/developer plans on **August 16, 2026** and recommends these GPT-OSS replacements. See the official [Groq deprecation page](https://console.groq.com/docs/deprecations).

The GPT-OSS models are used for text routes. Food-photo analysis needs a vision-capable route; the current configuration expects Gemini for that default path. Therefore, for photo analysis, configure a valid `GEMINI_API` key and do not assume a Groq text key alone enables image analysis.

The OpenRouter free fallback remains `meta-llama/llama-3.3-70b-instruct:free`. OpenRouter currently lists that model as free and text-only; free endpoints are rate-limited. See [OpenRouter model details](https://openrouter.ai/meta-llama/llama-3.3-70b-instruct%3Afree).

## 2. Startup settings and database schema

`JPA_DDL_AUTO` defaults to `update` to preserve the existing startup behaviour. The SQL migrations live in `db/migrations/` and must be applied to the production PostgreSQL database as part of the release process. Do not set `JPA_DDL_AUTO=none` until the schema has been migrated and checked against the current entities. `JPA_DDL_AUTO=validate` can be used on a Preview deployment to detect entity/schema mismatches before moving production to a non-mutating setting.

The project Dockerfiles now build and run on Java 21, matching `<java.version>21</java.version>` in `pom.xml`. The Vercel Dockerfile listens on `PORT` (default 80), binds to `0.0.0.0`, and uses `exec` so the JVM receives termination signals directly.

Hibernate SQL printing is off by default to prevent production logs from being flooded with SQL statements and to make actual warnings/errors easier to locate. It can be temporarily enabled with `JPA_SHOW_SQL=true` or a log-level override, but avoid enabling bind-parameter logs in production because they can disclose application data.

## 3. Interpreting the current Vercel log export

The previously supplied 400-line Vercel export contained INFO-level Hibernate SQL statements, not Java exception stack traces. The separately supplied 13 error records only said `Application exited with code 1`. Those records establish that a runtime process exited, but **do not identify why**. They do not prove that `PASSWORD_RESET_CODE_PEPPER` was missing, nor do they prove a database schema error or an AI provider failure.

This source version addresses one avoidable startup fragility: a missing password-reset pepper no longer prevents unrelated API routes from starting. The reset feature stays disabled until its dedicated pepper is supplied. Other essential settings (`DATABASE_URL` and a valid `JWT_SECRET`) remain mandatory.

After redeploying, open the failed Vercel deployment's Runtime Logs and inspect stdout/stderr immediately before the first `Application exited with code 1` record. The useful evidence is the first Java exception and its full `Caused by` chain, not the generic process-exit summary. Also check the deployment build logs for image build failures.

## 4. API behaviour fixes in this source version

- `PUT /api/profile/target-weight` is implemented; body: `{"targetWeightKg": 72.5}`. Send `null` to clear the optional target.
- `GET /api/subscription` is read-only and returns the caller's effective `plan`, `planName`, `state`, `active`, `expiresAt`, `term`, and `entitlements`. The client must not call user-side subscribe/cancel mutation routes that do not exist.
- Coach response JSON includes `flagged` so the client can distinguish a safety refusal.
- Photo analysis accepts an empty `items` array only when the model explains that no food is visible in `uncertainties`; the API no longer fabricates a zero-calorie meal for a photo without food.
- Chat, workout, nutrition-plan, and photo-analysis features retain their separate feature entitlements and their distinct daily limits. Monthly AI token spending remains governed by the backend's shared monthly entitlement and dollar spend guard.

## 5. Verification commands

Run these from the Spring project root after setting the local environment variables:

```bash
mvn test
mvn -DskipTests package
```

For Flutter, from the complete Flutter project root:

```bash
flutter pub get
flutter analyze
flutter test
```

The container environment used to prepare this patch did not have Maven, Flutter, or Dart installed, so these commands have **not** been executed here. The code changes and tests have been reviewed statically, but a successful local build and a post-deploy runtime check are still required.
