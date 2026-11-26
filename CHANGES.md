# Backend updated to match the Flutter app (docs/BACKEND_API.md)

## Before you run it

**1. pom.xml** is included in this delivery (your original was not in the zip, so it was rebuilt from your logs: compare it with yours and keep your Spring Boot version). It must have:
`spring-boot-starter-web`, `-data-jpa`, `-security`, `-validation` (needed for @Valid), your DB driver,
and `jjwt` 0.12+. Java 17+ (records are used).

**2. Environment**
| Variable | Purpose |
|---|---|
| `ANTHROPIC_API_KEY` | AI coach. Without it `POST /api/coach/chat` answers 503. |
| `COACH_MODEL` | Optional, defaults to `claude-sonnet-5-5`. |

**3. Database**: `ddl-auto=update` creates the new tables (`weight_logs`, `groups`, `group_members`,
`point_events`, `idempotency_records`) and new nullable columns on `workout_logs`
(`session_id`, `session_duration_seconds`, `log_date`) and `profiles` (`target_weight_kg`).
Old rows keep working (the code falls back to `performedAt`). If any existing `workout_days` rows use
numbers 1..7, renumber them to the API's 0..6 (0 = Saturday).

## What was added or changed

**Auth**: signup/login now return `{user, accessToken, refreshToken}`; refresh returns only the tokens.
New `GET /api/auth/me`. Emails are matched case-insensitively. Reusing an already-revoked refresh token
revokes all of that user's tokens (theft rule from the spec).

**Errors**: every non-2xx is `{message, errors?}`. 401/403 are JSON (no HTML page). Validation errors fill `errors`.

**Profile**: `GET /api/profile/me` (404 until onboarded), `POST /api/profile/onboarding` creates profile +
nutrition goal + generated plan in one transaction (calling again replaces them).

**Workout**: `GET /plan`, `POST/PUT/DELETE /plan/exercises`, `PUT /plan/days/{n}/order`,
`GET /alternatives`, `POST /logs` (volume, sets, duration, new PRs, streak), `GET /stats`.
Day numbers are 0 = Saturday ... 6 = Friday (`DayCodec`, the only place that converts).

**Nutrition**: `GET /summary` (goal + intake + burnedKcal), `POST /logs` and `POST /water` ADD to the day,
`DELETE /logs` resets macros. The server never uses its own "today".

**Progress**: `GET /overview`, `POST /weight` (Profile.weight follows the newest weigh-in only).

**Gym Crew**: create, join by secret code, my crews, leave, leaderboard (week/month/all).
**Coach**: `POST /api/coach/chat`, key stays on the server.

**Idempotency**: every plan/log/nutrition/weight write honours `Idempotency-Key`. The stored response is
saved in the same transaction as the work and replayed on a repeat. Concurrent duplicates get 503 (app retries).

**Rate limiting** (in memory, per instance): login/signup 10/min, refresh 30/min per IP;
join 10/min and coach 20/min per user.

## Decisions worth knowing (change them if you disagree)
- Burned kcal = 5.5 MET x profile weight x that day's session time. Needs the stored duration (new column).
- Points: 10 per workout + 5 per new PR (one `point_events` row per session, unique source id).
- Crew "challenge": 3 workouts per member per rolling 7 days. Remove from `GroupService` if unwanted.
- Plan generator and macro targets are in `logic/` (pure Java, unit tested). Mifflin-St Jeor, activity
  1.375/1.45/1.55 by days per week, goal adjustment -20% / +5% / +10%, protein 1.6-2.2 g/kg.
- Body-weight-only users on 3+ day plans get alternating full-body days (the library has one pulling exercise).
- Rate limiter reads the LAST X-Forwarded-For entry (the one your proxy appended).
- Strict refresh rotation means a lost refresh response logs that user out (their old token is "reused").

## Verification
Compiled with javac against hand-written stubs of the Spring/JPA/Jackson APIs used (type-checks all new code,
but NOT Spring/Hibernate runtime behaviour). The pure logic ran for real: 1,260 plan combinations, streak,
day codec, macros (`LogicTests`). **I did not boot the app or hit a database**, so run it once end to end
(onboarding -> add/move/delete an exercise -> log a workout -> create/join a crew) before shipping.

## Fix: ObjectMapper bean
The app failed to start because Spring Boot 4 uses Jackson 3 and exposes no `com.fasterxml` `ObjectMapper` bean.
`IdempotencyService` and `CoachService` now use `config/JsonSupport` (their own mapper) instead of injecting one.
