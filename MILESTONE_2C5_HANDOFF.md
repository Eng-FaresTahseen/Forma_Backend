# MILESTONE_2C5_HANDOFF.md

## 1. Source state
`Forma_Backend_Milestone_2C5_Source.zip` = M1 + 2A + 2B + 2C-1 + 2C-2 + 2C-3 + 2C-4A + 2C-4B + **2C-5**. Spring Boot 4.0.0, Java 21, package `com.ft.forma`. **Nothing compiled or run since Milestone 1.** Next migration number: **010** (009 = `app_release`). This was the final implementation milestone of the current backend roadmap; no later milestone prompt exists.

## 2. Completed
GitHub Releases Android update API (`docs/APP_UPDATES_API.md`): ADMIN `POST /api/admin/app-updates/sync`, user `GET /api/app-updates/check`, user `GET /api/app-updates/download` (302). Report: `MILESTONE_2C5_REPORT.md`. Checklist: section "Milestone 2C-5 additions".

## 3. Important implementation details
- `appupdate` package holds the logic; `GithubReleaseClient` is the test seam (real one: `JdkGithubReleaseClient`, unauthenticated `GET api.github.com/repos/{owner}/{repo}/releases/latest`).
- Checksum: GitHub `digest` (`sha256:<hex>`) preferred; else request `sha256` is mandatory; mismatch = 400.
- Repeat sync of the same release = refresh (200); other conflicts and lower versionCode = 409. Latest = highest stored versionCode.
- `DownloadUrlPolicy` is the single allow-list for storing and redirecting; it validates against the *current* configuration.
- `UpdatePolicy` is a pure function: available iff latest > current; force iff available and (current < minimumSupported or stored force).
- iOS: `platform=IOS` -> 400 with an App Store/TestFlight message.
- The `check` response's `downloadUrl` is a relative path; Flutter prefixes the API base URL. Flutter must call download without auto-redirect and fetch the APK from GitHub without the Authorization header, then verify SHA-256.
- Conventions reused: admin routes need no `SecurityConfig` change; DB-role re-check in the service; `ResponseStatusException` errors; `Clock` injection; register `@RequestBody` types in `RequestDtosHaveNoPrivilegeFieldsTest`.

## 4. Outstanding risks / before next work
Ask the user to run (if not done): `mvn -B clean test`; migrations 006-009 twice each; the 2C-3, 2C-4A, 2C-4B and 2C-5 checklist sections; fix compile/startup errors first. Suspects for 2C-5 are listed in checklist item 1. Real GitHub payload shape is unverified. Other carried-over items: see `MILESTONE_2C4B_TO_2C5_HANDOFF.md` section 4 and report section 7.

## 5. Documentation consolidation reminder (important)
The user wants, **after all backend milestones are done**, one consolidated **Flutter integration guide** and one **OpenAPI specification** covering the whole API (auth, profile, workouts, nutrition, progress, groups, coach, support, FAQ, redemption codes, subscriptions, admin, app updates). They were deliberately NOT created in 2C-5. Source material: `docs/*.md` (`APP_UPDATES_API.md`, `FAQ_AND_REDEMPTION_API.md`, `SUPPORT_API.md`, `ADMIN_API.md`, `ROLES_AND_ADMIN.md`, `AI_SCHEDULER.md`) and the controllers. Known gaps to resolve there: no user-facing route for the user's own plan/expiry; 401/429 retry semantics; per-instance rate limits.
