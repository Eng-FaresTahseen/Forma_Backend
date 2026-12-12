# MILESTONE_2C5_REPORT.md - GitHub Releases and Android app update API

**Build, tests, SQL execution, GitHub API calls and runtime: NOT RUN - explicitly skipped at the user's request.**
Everything below is a static-review result. Nothing was compiled, executed, committed, pushed or deployed; no GitHub, database or provider was contacted; `.env`, secrets and Vercel settings were not touched.

## 1. Scope
Implemented only 2C-5: ADMIN sync of the latest published GitHub release, authenticated update check, authenticated download redirect. Not implemented (by scope): Flutter UI, payments, push notifications, GitHub webhook, iOS updates, the consolidated Flutter guide and OpenAPI (deferred until all backend milestones are finished). Inspection was bounded: ZIP listing, the 2C-4B handoff, `SecurityConfig`, `RateLimitFilter`, FAQ admin controller/service/entity/migration (as convention reference), `HttpTransport`/`JdkHttpTransport`, `GlobalExceptionHandler`, `JsonSupport`, the DTO-privilege test, `.env.example`, `application.properties`, state/checklist tails.

## 2. Files
New: `db/migrations/009_app_releases.sql`; `entity/appupdate/{AppRelease, AppPlatform}`; `repository/appupdate/AppReleaseRepository`; `dto/AppUpdateDtos`; `appupdate/{AppUpdateConfig, GithubRelease, GithubReleaseClient, JdkGithubReleaseClient, GithubReleaseParser, GithubUnavailableException, DownloadUrlPolicy, UpdatePolicy, AppUpdateSyncService, AppUpdateService}`; `controller/{AdminAppUpdateController, AppUpdateController}`; tests `appupdate/{UpdatePolicyTest, DownloadUrlPolicyTest, GithubReleaseParserTest, AppUpdateSyncServiceTest, AppUpdateServiceTest}` (33 tests); `docs/APP_UPDATES_API.md`; `docs/FORMA_MILESTONE_2C5_PROMPT_COMPACT.md` (prompt copy); this report and `MILESTONE_2C5_HANDOFF.md`.
Changed: `RateLimitFilter` (one rule), `application.properties` (3 properties), `.env.example` (comment only; the three names were already present with placeholders), `RequestDtosHaveNoPrivilegeFieldsTest` (lists `SyncReleaseRequest`), `FORMA_PROJECT_STATE.md`, `LOCAL_VERIFICATION_CHECKLIST.md`. `SecurityConfig` unchanged. Old migrations untouched (latest before this: 008).

## 3. API contracts (details and JSON in `docs/APP_UPDATES_API.md`)
- `POST /api/admin/app-updates/sync` - ADMIN. Body `{versionCode, minimumSupportedVersionCode, forceUpdate?, sha256?}`. 201 created / 200 refreshed; errors 400, 401, 403, 404, 409, 422, 502, 503.
- `GET /api/app-updates/check?platform=ANDROID&currentVersionCode=N` - signed-in user. Fields: `updateAvailable, forceUpdate, platform, latestVersion, latestVersionCode, minimumSupportedVersionCode, releaseNotes, downloadUrl (Spring path), fileSizeBytes, sha256, publishedAt`.
- `GET /api/app-updates/download?platform=ANDROID&currentVersionCode=N` - signed-in user. 302 to GitHub; 404 no update; 502 stored URL invalid; 503 not configured.
- Policy: available iff latest versionCode > client's; force iff available and (client < minimumSupportedVersionCode or stored forceUpdate). No synced release -> 200 with `updateAvailable:false` and null fields.

## 4. Configuration
`GITHUB_RELEASE_OWNER`, `GITHUB_RELEASE_REPO`, `GITHUB_RELEASE_ASSET_NAME` -> `github.release.owner|repo|asset-name`. Placeholders only in `.env.example`. No GitHub token (public repository). Never called at startup. Empty/malformed (owner/repo charset, asset must end `.apk`) = not configured -> 503 on sync/download.

## 5. Database decisions
`app_release`: UNIQUE (platform, version_code) - also the index for "latest" (backward scan), so no extra index; UNIQUE (github_asset_id); CHECKs for platform, version bounds (`0 <= min <= version_code`), size, sha256 format and source, URL prefix `https://github.com/`; FK `synced_by` ON DELETE SET NULL. Entity and migration column lengths match. Duplicate policy: same release again refreshes (200); different release on same versionCode, same asset on another versionCode, or a lower versionCode than the latest -> 409; DB constraints back this up for races. The GitHub call is outside any transaction.

## 6. Security
ADMIN route covered by `/api/admin/**` plus a DB-role re-check; user routes by `anyRequest().authenticated()`. No userId/role/plan/platform/URL accepted from clients (test registered). Download URL comes only from the database and is validated (https, host `github.com`, default port, no userinfo/query/fragment/encoded separators/`..`, exact path `/owner/repo/releases/download/tag/asset`) at sync and again at redirect. GitHub host fixed to `api.github.com`; owner/repo only from validated config, so no SSRF input. Redirects from GitHub are not followed. No APK bytes pass through Spring. Error messages are generic; GitHub error details only reach the server log. The user response never exposes the GitHub URL, ids, checksum source or admin. Sync is rate limited 5/min per admin (per instance) to protect the 60/hour unauthenticated GitHub quota.

## 7. Risks and open points
1. Not compiled or run: possible compile errors (checklist item 1 lists suspects). Migration 009 and constraint names untested.
2. The real GitHub JSON (`digest` field, `state`, `browser_download_url`) is parsed from documented shape only; verify with one real release. If GitHub stops providing digests, sync requires the admin-supplied sha256 (a wrong one makes Flutter refuse the APK, which is fail-safe).
3. Download redirect: Flutter must not forward the `Authorization` header to GitHub (disable auto-redirect); documented, not enforceable server-side.
4. `releases/latest` is GitHub's notion of latest (by creation date, excluding drafts/prereleases); a re-published older release can be "latest" and then hits the 409 downgrade rule.
5. If owner/repo configuration changes, stored rows fail redirect validation until re-synced (fail-safe).
6. Release notes (Markdown from GitHub) are stored/returned as plain text, max 10000 chars; clients must not render HTML.
7. Check/download GET routes are not rate limited (filter only limits POST); both are cheap indexed reads / a redirect.
8. Carried over unchanged: per-instance rate limiter, Dockerfile Java 27 vs pom 21, nothing compiled since Milestone 1.

## 8. Verification status
**Build, tests, SQL execution, GitHub API calls and runtime: NOT RUN - explicitly skipped at the user's request.** 33 test methods added but never executed (static count 285 -> 318). Manual scenarios are in the checklist section "Milestone 2C-5 additions".
