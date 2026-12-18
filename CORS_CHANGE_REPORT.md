# CORS configuration change

## Files included

- `src/main/java/com/ft/forma/config/SecurityConfig.java` — adds a central `CorsConfigurationSource` and enables it in Spring Security before authentication, including OPTIONS preflight handling.
- `src/main/resources/application.properties` — maps environment variables to Spring properties.
- `.env.example` — documents the new environment variables and an example Angular origin.
- `src/test/java/com/ft/forma/config/CorsConfigurationTest.java` — covers multiple origins, trimming/deduplication, empty-origin fail-closed behavior, methods/headers, and credentials configuration.
- `docs/CORS_CONFIGURATION.md` — setup steps for local `.env` and Vercel.

## Configure your real Angular domain

Add this to the backend `.env`:

`CORS_ALLOWED_ORIGINS=https://YOUR-ANGULAR-DOMAIN`

Replace the placeholder with the exact Angular frontend origin. Multiple origins can be comma-separated. Include `https://` and any non-default port; do not include a path or trailing slash. No localhost origin is enabled by default.

`CORS_ALLOW_CREDENTIALS=false` is appropriate for the current Bearer JWT setup.

## Notes

- No database migration or Flutter change is required.
- The allowlist uses exact origins; no wildcard origin is configured.
- CORS is enabled through Spring Security, so browser preflight is handled before JWT authentication.
- Maven tests were not executed in this environment. Run `.\\mvnw.cmd clean test` from the backend project root after applying the ZIP.
