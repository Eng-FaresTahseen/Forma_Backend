# Vercel startup failure audit (December 2026)

Symptom: Vercel reports `could not connect to $PORT=80 ... did not accept TCP connections ... within the startup timeout (~28.5 s)`
for requests such as `POST /api/auth/login`.

**Verification status.** Static audit of the source ZIP plus the two Vercel log excerpts. Maven, Docker, PostgreSQL and Vercel were
**NOT RUN** (the sandbox has no Maven, no network and only JDK 21). The existing suite (597 tests) was not re-run: no Java source
changed. Everything marked "hypothesis" below needs the local measurements in section 6.

## 1. Finding

Nothing in the application hangs or blocks. The application is **too slow to bind its port inside Vercel's ~28.5 s window** on a
small container, and it is killed while still making progress:

- Both log excerpts end 29.1 s after the request arrived, and the last application line is within 0.4 s (run B) and 0.013 s
  (run A) of the Vercel error. The process was still working, not stuck.
- Spring Boot binds the HTTP port **last**: `Tomcat initialized with port 80` (logged while the context is being built) only
  creates Tomcat; the connector opens in the web-server lifecycle start, after **every** singleton bean (all 38 repositories, the
  EntityManagerFactory, services, security) exists. So "Tomcat initialized" is not "listening".
- Vercel runs the image as a Function (docs: Container Runtime, Functions limits). The default size is 1 vCPU / 2 GB. A scale-to-zero
  instance (idle 5 min in production, 30 s in preview) pays the full start-up on **every** cold start, not only after a deploy.

## 2. Evidence (run B, request arrival = 0 s; times derived from the log timestamps)

| Offset | Step | Note |
|---|---|---|
| +4.1 s | JVM `main` logs `Starting FormaApplication` | container + JVM boot |
| +8.1 s | first JPA log line (`Bootstrapping Spring Data JPA repositories`) | **4.0 s of pure class loading / scanning, no DB I/O yet** |
| +11.2 s | `Tomcat initialized with port 80` | **not bound yet** |
| +16.1 s | Hikari first connection added | 1.5 s for one connection |
| +16.7 s | Hibernate `Database info` | |
| +22.8 s | `JtaPlatformInitiator` | 6.0 s of Hibernate metadata / mapping work (CPU) |
| +28.5 s | `Initialized JPA EntityManagerFactory` | 5.7 s (SessionFactory + `ddl-auto=update` introspection) |
| +28.7 s | last application log (`QueryEnhancerFactories`) | repositories and the remaining beans still to come |
| +29.1 s | Vercel: could not connect to `$PORT` | killed |

Run A (separate cold start) shows the same shape and goes further: Database info +12.7 s, EntityManagerFactory +22.4 s,
`SpendConfig` +26.4 s, `GeminiKeyPool` +27.9 s, AuthenticationManager +29.1 s, killed at +29.1 s. The Hibernate step
(`JtaPlatformInitiator` to EntityManagerFactory) took 5.7 s and 5.6 s: a repeatable cost, not a network spike.
After the EntityManagerFactory run A still needed at least 6.7 s and was not finished, so the full cold start is roughly
**30 s at best and plausibly ~35 s**, against a ~28.5 s window (extrapolation, not measured).

## 3. What was checked and ruled out (source evidence)

| Item | Result |
|---|---|
| `@PostConstruct`, `InitializingBean`, `@EventListener`, `ApplicationListener`, `SmartLifecycle`, custom `TaskScheduler` | none in `src/main` |
| `ApplicationRunner`: `AiPriceSeeder`, `PlanCatalogueSeeder` (@Order 10), `PlanEntitlementSeeder` (@Order 20), `AdminBootstrap` | run **after** the context refresh, i.e. after the port is bound; cannot delay it |
| `@Scheduled`: `IdempotencyService.purgeOld` (cron 03:30), `AiQuotaReservationReaper` (initial delay 60 s), `SubscriptionExpirationJob` (initial delay 15 s) | start after refresh, with delays, on the scheduler thread; cannot delay the port |
| Config beans (`AiConfig`, `AiSchedulerConfig`, `AiQuotaConfig`, `SpendConfig`, `AppUpdateConfig`, `SecurityConfig`) | build objects only; the repository call in `SpendConfig.spendGuard` is inside a lambda that runs per AI request |
| `GeminiKeyPool`, `JwtService`, `JdkHttpTransport`, `JdkGithubReleaseClient` constructors | no network or DB work (`HttpClient` objects are built, not called) |
| `static {}` | only `PlanGenerator` (in-memory map) |
| `spring-boot-devtools` in `pom.xml` | optional runtime dependency; the Boot repackage excludes it from the jar by default |
| Explicit `@EnableJpaRepositories` / `@EntityScan` / own executors | none, so the Spring Boot JPA auto-configuration (and the property below) applies |
| Port wiring | `server.port=${PORT:8080}` + `-Dserver.port=${PORT:-80}`; log shows port 80; binding address `0.0.0.0`. Not changed. |

## 4. Confirmed vs hypothesis

Confirmed from logs/source: the process is alive and progressing when killed; the port binds only after all beans; the 4.0 s
before any DB access is CPU/class-loading time; Hibernate setup alone is ~12 s (run B) and repeatable; the runners/schedulers
are not on the critical path.

Hypotheses (need section 6 to prove): (a) the container is CPU-starved (1 vCPU) so JVM warm-up dominates, which the JVM flags
should reduce; (b) `ddl-auto=update` accounts for a large part of the 5.7 s Hibernate step (it reads table metadata for ~39 entities
over a cross-region connection); (c) the project simply grew past the window: `docs/DEPLOYMENT.md` records the app as live at
Milestone 1, since then it grew to 39 entities / 38 repositories.

## 5. Changes in this delta

| File | Change | Behaviour impact |
|---|---|---|
| `Dockerfile.vercel`, `Dockerfile` | `ENV JAVA_OPTS="-XX:TieredStopAtLevel=1 -XX:+UseSerialGC"` and `java $JAVA_OPTS ...` in `CMD`. Port/address handling untouched. Both files are edited because the logs cannot prove which one Vercel builds (both resolve to port 80). | none functional; C1-only JIT lowers peak CPU throughput of long-running hot code (for example BCrypt at login) in exchange for faster warm-up. Override or disable with a `JAVA_OPTS` env var in Vercel. |
| `application.properties` | `ddl-auto=${JPA_DDL_AUTO:update}` | none by default (still `update`) |
| `application.properties` | `spring.data.jpa.repositories.bootstrap-mode=${JPA_BOOTSTRAP_MODE:default}` | none by default |
| `application.properties` | `logging.level.org.hibernate.orm.connections.pooling=WARN` | removes the INFO block that printed the full JDBC URL, credentials included |
| `docs/VERCEL_STARTUP_AUDIT.md`, `FORMA_PROJECT_STATE.md` | this report; env var names | docs only |

No Java source, no seeder, no scheduled job and nothing in the Subscription System was changed.

## 6. Rollout and measurement

Local, mimicking a Vercel Function (use a staging database, or `JPA_DDL_AUTO=validate`, if you do not want a local run to execute the
same `update` that production does):

```bash
mvn -B test                                    # unchanged code; expect the previous 597
docker build -f Dockerfile.vercel -t forma-startup .
docker run --rm --cpus=1 --memory=2g -p 8080:80 --env-file .env forma-startup
```

Time until the port accepts TCP (the metric Vercel enforces):

```bash
# bash
s=$(date +%s.%N); until (echo > /dev/tcp/127.0.0.1/8080) 2>/dev/null; do sleep 0.25; done; echo "port open after $(echo "$(date +%s.%N)-$s" | bc) s"
```
```powershell
# PowerShell
$sw=[Diagnostics.Stopwatch]::StartNew()
do { try { $c=New-Object Net.Sockets.TcpClient('127.0.0.1',8080); $c.Close(); $ok=$true } catch { $ok=$false; Start-Sleep -Milliseconds 250 } } until ($ok)
"port open after {0:N1} s" -f $sw.Elapsed.TotalSeconds
```

Compare four runs (add `-e NAME=value` to `docker run`):

| Run | Env | Isolates |
|---|---|---|
| 1 | `JAVA_OPTS=""` | old behaviour (baseline) |
| 2 | (none: new default flags) | effect of the JVM flags |
| 3 | `JPA_DDL_AUTO=none` | cost of the schema introspection |
| 4 | `JPA_BOOTSTRAP_MODE=deferred` | port opens before Hibernate finishes |

A rule of thumb (a suggestion, not a Vercel number): aim for roughly 20 s or less locally, because Vercel adds ~4 s before `main`
and your database latency differs. For run 4 the log must show `Bootstrapping Spring Data JPA repositories in DEFERRED mode` and
`Tomcat started on port 80` **before** `Initialized JPA EntityManagerFactory`.

On Vercel, the line `Tomcat started on port 80` in the runtime logs is the proof the port bound; its absence means still failing.

Suggested order: (1) deploy this delta to a Preview deployment; (2) if the port still binds too late, set `JPA_BOOTSTRAP_MODE=deferred`
on Preview, confirm login works, then Production; (3) after one successful `JPA_DDL_AUTO=validate` run proves the schema matches
the entities, set `JPA_DDL_AUTO=none` in Production and switch back to `update` (or apply `db/migrations/*.sql`) for a deploy that
adds entities or columns. Why `deferred` is opt-in: it changes start-up semantics (requests that arrive early wait for the database
layer; repositories are still verified at `ContextRefreshedEvent`), and a deadlock class with background JPA bootstrap existed in
Spring Framework 6.2.0 to 6.2.1 (fixed in 6.2.2; Boot 4.0 uses Spring Framework 7). It could not be exercised here. Revert any step by
removing its env var.

Another no-code lever (not verified for your plan): on Pro/Enterprise the project's Function CPU can be raised to 2 vCPU / 4 GB.

## 7. Security: the JDBC URL with credentials was logged

Hibernate prints the JDBC URL at INFO (`HHH10001005`). `DATABASE_URL` currently carries `user=` and `password=` query parameters, so
the credentials were written to the Vercel runtime logs (and to the exported log file). Treat that password as compromised.

1. Rotate the database password in Supabase now; update Vercel after rotating.
2. Remove the credentials from the URL. Set `DATABASE_URL` to the JDBC URL **without** `user`/`password` parameters and add
   `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` (Spring Boot relaxed binding maps them to
   `spring.datasource.username/password`; no code change). Mark both as sensitive in Vercel.
3. This delta silences the leaking log line as defence in depth, but step 2 is the actual fix.
4. Redact the password in any saved copy of the log export and in any chat or ticket where it was pasted.

## 8. Other observations (not changed)

- The start-up log warns that the AI budget mode is `ENFORCE` with no `AI_BUDGET_DAILY_USD` / `AI_BUDGET_MONTHLY_USD`: every **paid**
  provider attempt is denied until both are set (zero-priced routes still work). Unrelated to start-up, but production-relevant.
- `spring.jpa.show-sql=true` with `format_sql=true` logs and pretty-prints every statement; safe to turn off later to cut log noise and CPU.
