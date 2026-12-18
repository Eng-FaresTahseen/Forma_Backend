# Milestone 1 — Backend Foundation Report

## Implemented

- Added `WorkoutAction` persistence with `PENDING`, `APPLIED`, `REJECTED`, and `EXPIRED` lifecycle statuses reserved in the domain model.
- Added `ADD_WORKOUT_TO_EXISTING_PLAN` action type.
- Added migration `027_coach_workout_actions.sql` for Supabase PostgreSQL.
- Added `WorkoutActionService`, which stores only validated proposals and never changes workout-plan tables.
- Added server-generated action metadata to `AutoChatData.action` while preserving the existing chat response envelope.
- Integrated pending-action creation into the existing AUTO response flow, after plan entitlement checks and structured parsing.
- Updated the Shafeq prompt and structured workout DTO/parser to support backend weekday numbering (`0=Saturday` through `6=Friday`) and an explicit integer `targetReps` separate from display reps/ranges.
- A proposal is actionable only when the user already has a workout plan, day numbers are present and unique, and every exercise has sets and valid target reps. Otherwise the existing workout widget can still be returned without an action.
- Pending action TTL defaults to 24 hours and is configurable with `coach.actions.pending-ttl-hours` (bounded to 1–168 hours).
- Added API contract documentation and focused tests.

## Files created

- `src/main/java/com/ft/forma/entity/coach/action/WorkoutAction.java`
- `src/main/java/com/ft/forma/entity/coach/action/WorkoutActionStatus.java`
- `src/main/java/com/ft/forma/entity/coach/action/WorkoutActionType.java`
- `src/main/java/com/ft/forma/repository/coach/action/WorkoutActionRepository.java`
- `src/main/java/com/ft/forma/service/coach/action/WorkoutActionService.java`
- `src/test/java/com/ft/forma/service/coach/action/WorkoutActionServiceTest.java`
- `db/migrations/027_coach_workout_actions.sql`
- `docs/SHAFEQ_AGENT_MILESTONE_1_API.md`

## Files modified

- `src/main/java/com/ft/forma/dto/StructuredDtos.java`
- `src/main/java/com/ft/forma/logic/StructuredOutputParser.java`
- `src/main/java/com/ft/forma/service/CoachConversationService.java`
- `src/main/java/com/ft/forma/service/CoachPrompts.java`
- `src/test/java/com/ft/forma/logic/StructuredOutputParserTest.java`

## API contract

For AUTO chat responses with an executable proposal, action metadata is returned at `data.action`. The existing `reply`, `type`, `data.blocks`, and top-level `blocks` behavior is retained. See `docs/SHAFEQ_AGENT_MILESTONE_1_API.md` for the exact contract and readiness rules.

## Database

Apply `db/migrations/027_coach_workout_actions.sql` to the existing Supabase database. The table stores the authenticated user's UUID, action type/status, validated JSON proposal, timestamps, and optional execution timestamp. It does not mutate workout tables and does not add a foreign key, following the existing coach persistence convention.

## Tests

Added tests for:
- Parsing `dayNumber` and `targetReps` in AUTO workout data.
- Restoring server-created action metadata from a persisted AUTO response.
- Creating pending actions from complete proposals.
- Refusing proposals missing execution fields.
- Refusing target reps outside a displayed range.
- Refusing duplicate weekday assignments.
- Refusing add-to-existing-plan actions when the user has no existing workout plan.

**Execution status:** Tests were not executed in this environment. The supplied ZIP does not include Maven Wrapper (`mvnw`), and Maven is not installed in the execution environment. Java 21 is available. No test is claimed as passing.

## Deliberately not implemented

- No apply/confirm/reject endpoints.
- No workout-plan writes or execution.
- No Flutter changes.
- No nutrition, food-log, navigation, or progress actions.
- No changes to authentication, subscription, provider routing, quota, or usage accounting.

## Milestone 2 requirements

- Add authenticated action retrieval/confirmation/rejection endpoints.
- Load actions by both action ID and authenticated user ID.
- Enforce PENDING status and expiration; persist EXPIRED when appropriate.
- Make confirmation idempotent and concurrency-safe.
- Revalidate the stored payload and current workout plan at execution time.
- Append exercises through existing workout business rules in one transaction; do not replace the user's plan.
- Use the stored payload, never a replacement payload submitted by Flutter.
- Return the updated workout plan so Flutter can refresh through its existing synchronization architecture.
