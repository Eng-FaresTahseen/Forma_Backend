# Milestone 2 — Secure Workout Action Execution

## Scope completed

Implemented backend-only retrieval, confirmation, and rejection for persisted Shafeq workout actions. No Flutter changes and no database schema change were required.

## Files created

- `src/main/java/com/ft/forma/dto/CoachActionDtos.java`
- `src/test/java/com/ft/forma/service/coach/action/WorkoutActionExecutionTest.java`
- `src/test/java/com/ft/forma/service/WorkoutPlanAiAppendTest.java`
- `MILESTONE_2_REPORT.md`

## Files modified

- `src/main/java/com/ft/forma/entity/coach/action/WorkoutAction.java`
- `src/main/java/com/ft/forma/repository/coach/action/WorkoutActionRepository.java`
- `src/main/java/com/ft/forma/service/coach/action/WorkoutActionService.java`
- `src/main/java/com/ft/forma/service/WorkoutPlanService.java`
- `src/main/java/com/ft/forma/controller/CoachController.java`
- `src/test/java/com/ft/forma/service/coach/action/WorkoutActionServiceTest.java`
- `docs/SHAFEQ_AGENT_MILESTONE_1_API.md`

## API endpoints

- `GET /api/coach/actions/{id}` — retrieve an owned action and materialize expiry when due.
- `POST /api/coach/actions/{id}/confirm` — confirm the server-stored proposal; no body is accepted.
- `POST /api/coach/actions/{id}/reject` — reject a pending proposal; no body is accepted.

The exact response contracts, HTTP statuses, and lifecycle behavior are documented in `docs/SHAFEQ_AGENT_MILESTONE_1_API.md`.

## Security and transaction behavior

- Every endpoint uses `CurrentUser.id()`; user IDs are never accepted from the request.
- Repository lookup is scoped by both action ID and authenticated user ID. Foreign and nonexistent actions both return 404.
- Confirm/reject use a pessimistic row lock to serialize concurrent transitions.
- Confirmation uses the persisted payload; callers cannot submit a replacement payload.
- The workout-plan changes and `PENDING -> APPLIED` transition share one transaction.
- Repeated confirmation does not append a second time; repeated rejection is also idempotent.
- Expired actions transition to `EXPIRED`; they cannot be applied.
- Rejected/applied actions cannot be transitioned again.

## Workout append behavior

- Proposed exercises are appended to the matching existing weekday. Existing exercises and sets are preserved.
- Missing weekday rows are created.
- The existing `WorkoutPlanService` domain path and `DayNamer` are reused.
- `targetReps` is repeated across the proposed set count; unknown weights are initialized to `0.00 kg`.
- The current workout schema has no rest-period column. `restSeconds` stays in the saved action proposal and is not written into the existing workout plan. Proposal title/goal/notes also do not overwrite the user's plan metadata.

## Tests added/updated

- Valid proposal application and terminal status.
- Repeated confirmation idempotency.
- Expired proposal behavior.
- Rejection prevents application and is idempotent.
- Applied action cannot be rejected.
- Owner scoping / 404 behavior.
- Expiry materialization on read.
- Invalid stored JSON structure is rejected before execution.
- Workout append behavior preserves existing plan name, description, and exercises; added exercise sets use `targetReps` and zero weight.

**Execution status:** Tests have been added but were not executed in this environment: Maven and a Maven Wrapper are not present in the supplied project/runtime. The user should run `./mvnw test` or `mvn test` in their backend checkout and share the output. No test is claimed as passing.

## Database migration

No new migration is required for Milestone 2. The existing `027_coach_workout_actions.sql` schema already supports all action states and `executed_at`.

## Deliberately excluded

- Flutter integration.
- Nutrition, food logging, navigation, or progress actions.
- Replacing workout plans.
- Persisting rest periods or AI proposal metadata into workout-plan tables.
- Changes to authentication, subscription tiers, AI providers, quota, or usage accounting.
