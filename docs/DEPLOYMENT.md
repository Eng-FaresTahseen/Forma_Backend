# Deployment notes (Milestone 1)

## What the repository shows
- `vercel.json` is exactly `{ "framework": "container" }`.
- `Dockerfile` is a two-stage build (`maven:3.10-eclipse-temurin-27` -> `eclipse-temurin:27-jre`), `PORT=80`,
  starts `java -jar app.jar`.
- So Vercel is building and running the Spring Boot backend **as a container**, not through a
  Spring "runtime". Milestone 1 did **not** modify `Dockerfile`, `vercel.json` or `pom.xml`.
- No `mvnw`, no Flyway/Liquibase migrations exist. The schema is managed by Hibernate
  (`spring.jpa.hibernate.ddl-auto=update`).

## Verification status (be honest about it)
- The Claude sandbox that wrote Milestone 1 could not reach Maven Central, so it never ran
  `mvn test` / `mvn package` / `docker build`. The project owner later reported running them locally:
  72 tests passed, the Maven package succeeded and the Docker image built (user-reported, not
  re-checked by Claude; see MILESTONE_1_REPORT.md).
- Vercel's current limits for the container runtime (max request duration, memory, concurrency,
  scale-to-zero / cold starts, whether instances are long-lived) were **not checked**. Look them up
  in your Vercel plan before relying on any number below.
- The Dockerfile pins Java 27 images while `pom.xml` says `java.version` 21. That already worked
  for you (the app is live); nothing was changed.

## Design choices made because of the deployment
| Concern | Decision |
|---|---|
| Request duration | One AI call is bounded by `AI_TOTAL_BUDGET_SECONDS` (default 55 s), `AI_ATTEMPT_TIMEOUT_SECONDS` (20 s per HTTP attempt) and `AI_MAX_CANDIDATE_ATTEMPTS` (3). If your Vercel function limit is shorter, lower these. |
| No sleeping | Retries never `sleep`; a transient error is retried once immediately, then the next model is tried. |
| Shared state | The **daily message quota and usage log are in PostgreSQL** (works across instances). |
| Per-instance state | Provider cooldowns (`ProviderHealthTracker`), the Gemini key-pool rest times and the existing `RateLimitFilter` are **in memory, per instance**. With several instances each learns separately. This costs a few extra provider calls, it never breaks correctness. No global in-memory queue was built. |
| Scheduling / priority | **Still NOT implemented** (2B spec section 6, deferred; see `MILESTONE_2B_TO_2C_HANDOFF.md`). It must use PostgreSQL (e.g. `SELECT ... FOR UPDATE SKIP LOCKED`), not process memory. |
| Extra infrastructure | None required by Milestone 1. |

## Environment variables
Never commit `.env`. `.env.example` lists names only.

Add these **manually** in Vercel > Project > Settings > Environment Variables (Production and Preview as
needed). Milestone 1 did not touch any Vercel setting:

| Name | Required | Notes |
|---|---|---|
| `DATABASE_URL` | yes (already set) | JDBC URL. |
| `JWT_SECRET` | yes (already set) | |
| `GEMINI_API` | one provider at least | One key or comma-separated list. Older `GEMINI_API_KEYS` / `GEMINI_API_KEY` still work. |
| `GROQ_API` | optional | Provider skipped when empty. |
| `OPENROUTER_API` | optional | Provider skipped when empty. |

Everything else (`AI_ROUTE_*`, `AI_*`, `COACH_*`) is optional tuning; defaults live in
`application.properties`.

Caution: if an env var is *defined but empty* (e.g. `GEMINI_API=`), Spring treats it as set and does
not fall through to `GEMINI_API_KEYS`. Delete empty variables instead of leaving them blank.

## Safe rollout suggestion (for you, not done here)
1. Review the diff locally; run `mvn test` and `mvn -B clean package`.
2. Push a **branch** (Preview Deployment), add the three keys to the Preview environment, test `/api/coach/chat`.
3. Only then merge to the production branch.
4. The new table `ai_usage_event` is created automatically at startup (`ddl-auto=update`);
   `db/migrations/001_ai_usage_event.sql` is the same schema for manual use.

## Photo uploads (Milestone 2B)
- Vercel Functions reject request bodies over **4.5 MB** (Vercel docs, checked Dec 2026). The container is served as a Vercel Function, so
  the whole multipart request must stay below that. Defaults: file <= 3,000,000 bytes (`COACH_IMAGE_MAX_BYTES`), whole request <= 3,300,000 bytes
  (`COACH_IMAGE_MAX_REQUEST_BYTES`). They map to `spring.servlet.multipart.max-file-size` / `max-request-size`; oversize answers 413.
  If you raise one, raise the other and keep it below 4.5 MB (base64 to the provider adds ~33%, which is a separate, outbound request).
- `spring.servlet.multipart.file-size-threshold=4MB`: uploads stay in memory, no temp file is written to the container disk. Nothing is persisted.
- The model call for a photo is slower than chat: it still obeys `AI_TOTAL_BUDGET_SECONDS` (55 s) / `AI_ATTEMPT_TIMEOUT_SECONDS`. Lower them if your Vercel function duration is shorter.
- New table `image_usage` (auto-created; manual SQL `db/migrations/003_image_usage.sql`). New optional env names: `COACH_IMAGE_MAX_BYTES`,
  `COACH_IMAGE_MAX_REQUEST_BYTES`, `COACH_IMAGE_FREE_DAILY`, `COACH_IMAGE_PREMIUM_DAILY`. A vision-capable model must be configured (see `AI_PROVIDERS.md`).
