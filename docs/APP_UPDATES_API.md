# App Updates API (Milestone 2C-5)

Android APKs are hosted as assets of a **GitHub Release** in a **public** repository. Spring is the only API the app talks to:
an ADMIN syncs the latest release into the database, the app asks Spring whether it is behind, and the app downloads
through a Spring redirect to the verified GitHub asset URL. Spring never proxies APK bytes and never uses a GitHub token.

Status: **public website reads, exact-origin CORS, and admin-only sync are implemented. Targeted backend tests passed for route access and origin allowlisting. The full test suite, SQL execution, GitHub API calls, and deployed runtime have not been verified.**

iOS is out of scope: iOS builds are distributed through the App Store / TestFlight. `platform=IOS` is answered with 400.

Errors use the project shape `{"message": "...", "errors": {...}}` (4xx/5xx), never stack traces or GitHub details.

## Configuration

| Variable | Meaning |
|---|---|
| `GITHUB_RELEASE_OWNER` | owner of the public repository (letters, digits, `-`, `_`) |
| `GITHUB_RELEASE_REPO` | repository name |
| `GITHUB_RELEASE_ASSET_NAME` | exact asset file name, must end in `.apk` (expected: `forma-android.apk`) |
| `CORS_ALLOWED_ORIGINS` | comma-separated exact browser origins allowed to call the API; production must include the website origin (default: `http://localhost:4200`) |

Read from the environment into `github.release.owner|repo|asset-name`; `.env.example` holds placeholders only. Nothing is
called at startup. Empty or malformed values mean "not configured": sync and download answer **503**; update-check keeps
working from the database.

## Endpoints

| Method + path | Who | Purpose |
|---|---|---|
| `POST /api/admin/app-updates/sync` | ADMIN only (`/api/admin/**`; service re-checks the DB role) | fetch + store the latest published release |
| `GET /api/app-updates/check?platform=ANDROID&currentVersionCode=12` | public | is an update available / mandatory |
| `GET /api/app-updates/download?platform=ANDROID&currentVersionCode=12` | public | 302 to the verified GitHub APK |

The website can read release metadata and download the APK without an account. Publishing a release remains an ADMIN-only
operation; the sync route is not public. USER token on the admin route: 403. Rate limit (per instance): sync 5/minute per admin.

## Sync - `POST /api/admin/app-updates/sync`

Request (the GitHub tag cannot tell us these, so the admin states them; no platform, URL, user or role fields are accepted;
unknown properties are ignored):

```json
{ "versionCode": 12, "minimumSupportedVersionCode": 8, "forceUpdate": false, "sha256": "<64 hex, only if GitHub has no digest>" }
```

Rules: `versionCode` 1..2100000000; `minimumSupportedVersionCode` 0..`versionCode`; `forceUpdate` defaults to `false`;
`sha256` is 64 hex characters (stored lower-case).

Steps: ADMIN check -> validate body -> configuration check -> `GET https://api.github.com/repos/{owner}/{repo}/releases/latest`
(published, non-draft, non-prerelease only; draft/prerelease/unpublished is rejected anyway) -> asset with the **exact**
configured name (must be `uploaded`, size 1 byte..1 GiB) -> its `browser_download_url` must equal
`https://github.com/{owner}/{repo}/releases/download/{tag}/{assetName}` (see Redirect safety) -> checksum -> duplicate rules -> save.

Stored: tag (`versionName`), release name, notes (trimmed, max 10000 chars), publication time, asset name/size, validated URL,
checksum + its source, versionCode, minimumSupportedVersionCode, forceUpdate, GitHub release/asset ids, syncing admin.

**Checksum.** If GitHub reports a `sha256:` digest for the asset it is used (`sha256Source: GITHUB_DIGEST`); a supplied
`sha256` must then match it or the sync is 400. Without a GitHub digest the request **must** carry `sha256`
(`sha256Source: ADMIN_SUPPLIED`); otherwise 400. Nothing is guessed or left empty.

**Repeat sync / duplicates.** One row per `(platform, versionCode)` and one per GitHub asset (unique constraints).
- Same release + asset + versionCode again -> the row is **refreshed** (notes, checksum, policy fields): **200**, `created:false`.
- versionCode already used by a different release, asset already synced as another versionCode, or versionCode **lower** than the
  latest stored one -> **409**, nothing written. Every release therefore needs a higher versionCode (also for a rollback build).
- A lost race on the unique constraint -> 409 "retry".

Success (201 created / 200 refreshed; `Cache-Control: no-store`):

```json
{ "created": true,
  "release": { "id": "uuid", "platform": "ANDROID", "versionCode": 12, "versionName": "v1.2.0", "releaseName": "Forma 1.2",
    "publishedAt": "2026-12-01T10:00:00Z", "assetName": "forma-android.apk", "fileSizeBytes": 48211093,
    "sha256": "<64 hex>", "sha256Source": "GITHUB_DIGEST", "minimumSupportedVersionCode": 8, "forceUpdate": false,
    "githubReleaseId": 99, "githubAssetId": 7,
    "githubDownloadUrl": "https://github.com/OWNER/REPO/releases/download/v1.2.0/forma-android.apk",
    "createdAt": "...", "updatedAt": "..." } }
```

| Status | Meaning |
|---|---|
| 200 / 201 | refreshed / created |
| 400 | invalid body, missing or mismatching sha256 |
| 401 / 403 | not signed in / not ADMIN |
| 404 | no published release in the configured repository |
| 409 | draft/prerelease/unpublished latest release; versionCode or asset conflict; lost race |
| 422 | required asset missing, not uploaded, or unusable size; unusable tag |
| 502 | GitHub unreachable, rate limited (60 unauthenticated requests/hour/IP), unreadable answer, or an unexpected download URL |
| 503 | server configuration missing or malformed |

## Update check - `GET /api/app-updates/check`

Parameters: `platform` (`ANDROID`, case-insensitive; `IOS` -> 400 with an App Store/TestFlight message; anything else 400) and
`currentVersionCode` (integer 0..2100000000; missing/negative/non-numeric/too large -> 400).

```json
{ "updateAvailable": true, "forceUpdate": false, "platform": "ANDROID",
  "latestVersion": "v1.2.0", "latestVersionCode": 12, "minimumSupportedVersionCode": 8,
  "releaseNotes": "Bug fixes", "downloadUrl": "/api/app-updates/download?platform=ANDROID&currentVersionCode=11",
  "fileSizeBytes": 48211093, "sha256": "<64 hex>", "publishedAt": "2026-12-01T10:00:00Z" }
```

`releaseNotes` is plain text/Markdown from GitHub: render it as text, never as HTML. `downloadUrl` is a **path on this API**
(prefix it with the API base URL) and is `null` when no update is available. The raw GitHub URL, GitHub ids, sha256 source and
the syncing admin are never returned to ordinary users.

Policy (`UpdatePolicy`):
- `updateAvailable` = latest stored Android versionCode **>** `currentVersionCode`.
- `forceUpdate` = `updateAvailable` and (`currentVersionCode < minimumSupportedVersionCode` **or** stored `forceUpdate`).
- An up-to-date (or newer) client always gets `updateAvailable:false, forceUpdate:false`; latest-release fields stay filled, `downloadUrl` is `null`.
- **No release synced yet:** 200 `{ "updateAvailable": false, "forceUpdate": false, "platform": "ANDROID" }` with every other field `null`. No version is invented.

## Download redirect - `GET /api/app-updates/download`

Same parameters. Re-checks that the client is behind the latest release, then answers **302 Found** with `Location` = the stored
GitHub asset URL, `Cache-Control: no-store`, empty body.

| Status | Meaning |
|---|---|
| 302 | redirect to GitHub |
| 400 | invalid parameters |
| 404 | no update available (up to date, or nothing synced) |
| 502 | the stored URL failed validation (never redirected) |
| 503 | server configuration missing |

**Redirect safety.** The target is never taken from the client. Before redirecting (and before storing) the URL must be `https`,
host exactly `github.com`, default port, no credentials/query/fragment, no encoded slash/dot or `..`, and the path exactly
`/{configuredOwner}/{configuredRepo}/releases/download/{tag}/{configuredAssetName}`. If the configuration is changed to another
repository, old rows are refused until re-synced.

## Flutter notes (for the later consolidated guide)

1. Call `check` on app start; show an optional prompt or a blocking screen when `forceUpdate` is true.
2. Call `download` **with** the `Authorization` header but **do not follow redirects automatically** (`followRedirects: false`); read `Location` and download the APK from GitHub **without** the Authorization header, so the access token never reaches another host.
3. Compute SHA-256 of the downloaded file and compare it with `sha256` from `check` (case-insensitive hex). Delete the file and refuse to install on mismatch. Compare `fileSizeBytes` as an early sanity check.
4. Android install permission and UI are Flutter's job. The APK must be signed with the same key as the installed app and have a higher `versionCode`.
