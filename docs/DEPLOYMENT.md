# Deployment notes (Milestone 1)

## What the repository shows
- `vercel.json` is exactly `{ "framework": "container" }`.
- `Dockerfile` is a two-stage build (`maven:3.10-eclipse-temurin-27` -> `eclipse-temurin:27-jre`), `PORT=80`,
  starts `java -jar app.jar`.
- So Vercel is building and running the Spring Boot backend **as a container**, not through a
  Spring "runtime". Milestone 1 did **not** modify `Dockerfile`, `vercel.json` or `pom.xml`.
- No `mvnw`, no Flyway/Liquibase migrations exist. The schema is managed by Hibernate
  (`spring.jpa.hibernate.ddl-auto=update`).

## NOT verified (be honest about it)
- Nothing was built or deployed in the session that produced this ZIP: the sandbox could not reach
  Maven Central, so `mvn test` / `mvn package` / `docker build` were **not run** (see MILESTONE_1_REPORT.md).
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
| Scheduling / priority | Not implemented (Milestone 2). It must use PostgreSQL (e.g. `SELECT ... FOR UPDATE SKIP LOCKED`), not process memory. |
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
