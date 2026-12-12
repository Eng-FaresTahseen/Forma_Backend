# FORMA BACKEND — MILESTONE 2C-5
## GitHub Releases & Android App Update API

You are working on the existing Forma Spring Boot backend. This is a fresh conversation.

The user attaches:
1. The complete backend source ZIP produced after Milestone 2C-4B.
2. This prompt.

The source ZIP is the single source of truth. Do not rely on previous chats or assumed project structure.

## 1. Scope and token-saving rules

Implement **Milestone 2C-5 only**: backend support for publishing and checking Android app updates through GitHub Releases.

Do not implement Flutter UI, payment processing, push notifications, a GitHub webhook, or unrelated features. Do not revisit earlier milestones unless a direct compatibility fix is essential.

- First list the ZIP contents.
- Read `FORMA_PROJECT_STATE.md`, the 2C-4B handoff, and only relevant release/update, security, configuration, migration, and API-documentation files.
- Verify the actual latest migration number before adding a migration.
- Do not scan or reread the entire project.
- Do not run Maven/Gradle, tests, builds, Docker, dependency installation, benchmarks, or live API calls.
- Do not connect to GitHub, Supabase, AI providers, or production services.
- Do not commit, push, merge, or deploy.
- Do not modify `.env`, secrets, or Vercel settings.
- You may add focused test source files, but never execute them.
- Clearly mark verification: **NOT RUN — explicitly skipped at the user's request.**

## 2. Intended architecture

GitHub Releases hosts the APK. Spring is the single API gateway used by Flutter:

1. An ADMIN triggers a manual sync after publishing a GitHub Release.
2. Spring retrieves the latest **published** release from the configured public GitHub repository and saves the release metadata in the database.
3. Flutter calls Spring to check whether an update is available.
4. When the user chooses download, Flutter calls Spring. Spring responds with an HTTP redirect (302 or 307) to the verified GitHub APK asset URL. Spring must not proxy or buffer APK bytes.

Use the existing project HTTP client, error handling, authentication, and persistence conventions where practical. Do not introduce a GitHub token for a public repository unless the existing source proves one is required. Never expose GitHub credentials or internal exception details.

## 3. Configuration

Support environment-based configuration using these exact names unless the existing source already defines an equivalent convention:

- `GITHUB_RELEASE_OWNER`
- `GITHUB_RELEASE_REPO`
- `GITHUB_RELEASE_ASSET_NAME` (expected asset name: `forma-android.apk`)

Do not hardcode repository owner/repository or secrets. Update `.env.example` with placeholder values only. Do not put real credentials in any file.

The configured repository is expected to be public. Handle missing configuration and GitHub API errors gracefully. Do not call GitHub during application startup.

## 4. Release sync — ADMIN only

Implement a manual endpoint under `/api/admin/app-updates`, preferably:

`POST /api/admin/app-updates/sync`

The exact route may follow existing conventions, but document it.

The sync operation must:
- Fetch the latest **published, non-draft, non-prerelease** release from the configured GitHub repository.
- Find the configured APK asset by exact asset name.
- Reject the sync if the release or required asset is missing.
- Persist release tag/version, release name/notes, publication time, asset name, asset size, and validated `browser_download_url`.
- Capture Android `versionCode`, `minimumSupportedVersionCode`, and `forceUpdate` metadata. These values are not reliably inferred from a GitHub tag, so accept them explicitly in a validated admin request unless the existing project already has a trustworthy source for them. Validate that versionCode is positive and minimumSupportedVersionCode is non-negative and not greater than versionCode.
- Capture a SHA-256 checksum. Prefer a trustworthy GitHub asset digest when available; otherwise require the admin sync request to supply a valid 64-character hexadecimal SHA-256. Do not invent a checksum or silently store an empty value.
- Avoid creating duplicate records for the same platform/versionCode or release asset. Define whether a repeated sync updates the existing record or returns a clear conflict, and document it.
- Return a safe summary. Never return secrets or internal stack traces.

Do not fetch draft/prerelease versions. Do not accept an arbitrary download URL from the request body.

## 5. User update-check API

Implement an authenticated endpoint such as:

`GET /api/app-updates/check?platform=ANDROID&currentVersionCode=12`

Use the exact route and parameter names consistently in code and docs.

For this milestone, support Android APK updates. Do not pretend an APK is an iOS update; document that iOS distribution remains through the App Store/TestFlight and is out of scope.

The response should clearly include:
- `updateAvailable`
- `forceUpdate`
- latest version/tag and `versionCode`
- `minimumSupportedVersionCode`
- `releaseNotes`
- a Spring download endpoint URL (not the raw GitHub URL)
- `fileSizeBytes`
- `sha256`
- publication timestamp

Define the policy precisely:
- An update is available only when the latest stored Android `versionCode` is greater than the client's `currentVersionCode`.
- An update is mandatory when the client's version is below `minimumSupportedVersionCode`; otherwise apply the stored force-update policy only to clients that are behind the latest release.
- If no release has been synced, return a safe, documented no-update/unavailable response; do not fabricate a version.
- Validate missing, negative, malformed, or unreasonable version inputs.

Do not expose any ADMIN-only metadata to ordinary users.

## 6. Download redirect

Implement an authenticated endpoint such as:

`GET /api/app-updates/download?platform=ANDROID&currentVersionCode=12`

It should re-check that a newer release is available and return an HTTP redirect to the stored GitHub APK `browser_download_url`.

Security requirements:
- Never accept a redirect URL from the client.
- Validate the stored URL is HTTPS and belongs to the expected GitHub release-download host/path before redirecting.
- Do not permit arbitrary external redirects or SSRF.
- Do not proxy APK bytes through Spring.
- Return a clear status when no update is available.

Document that Flutter should download the redirected file and verify its SHA-256 before installation. Android installation permission/UI belongs to Flutter and is out of scope.

## 7. Database and security

- Create the next migration after verifying the current sequence; never edit old migrations.
- Persist release metadata with clear platform/version uniqueness and indexes justified by queries.
- Keep entity and migration schemas aligned.
- ADMIN sync endpoint must be ADMIN-only using the project's current role-security convention.
- Update/check/download endpoints must require the appropriate authenticated user access according to existing conventions.
- Do not accept userId, role, plan, or arbitrary URL fields from clients.
- Reuse existing exception/response conventions.

## 8. Documentation and tests

Create `docs/APP_UPDATES_API.md` with exact implemented endpoints, permissions, configuration names, request/response JSON examples, status codes, sync behavior, update/force-update rules, redirect behavior, checksum verification, and iOS limitation.

Update `FORMA_PROJECT_STATE.md` and `LOCAL_VERIFICATION_CHECKLIST.md`.

Add focused test source files for metadata validation, version/force-update policy, missing asset/config behavior where feasible, duplicate sync behavior, and redirect URL validation. Do not execute them.

The user also wants a final consolidated Flutter integration guide and OpenAPI specification after all backend milestones. Do not create the final all-project documents in this milestone; make sure this milestone's API documentation is accurate so it can be consolidated later.

## 9. Deliverables

Return:
1. `Forma_Backend_Milestone_2C5_Source.zip` — complete project, including build files, Docker files, `vercel.json`, migrations, docs, `.env.example`, and tests. Exclude `.env`, secrets, `.git`, `target`, caches, and build artifacts.
2. `MILESTONE_2C5_REPORT.md` — scope, files changed, API contracts, configuration, database decisions, security, risks, and verification status.
3. Updated `FORMA_PROJECT_STATE.md`.
4. `MILESTONE_2C5_HANDOFF.md` — completed work, important implementation details, outstanding risks, and final documentation consolidation reminder.
5. Updated `LOCAL_VERIFICATION_CHECKLIST.md` with manual sync, authorization, update-check, mandatory-update, redirect, checksum, and error scenarios.

Do not create a later milestone prompt. This is the final implementation milestone in the current backend roadmap.

## 10. Final restrictions

Do not claim compilation, tests, SQL execution, GitHub API verification, runtime success, or deployment.

Report exactly:

**Build, tests, SQL execution, GitHub API calls and runtime: NOT RUN — explicitly skipped at the user's request.**

If any part cannot be completed safely, stop at a coherent checkpoint and report precisely what remains.
