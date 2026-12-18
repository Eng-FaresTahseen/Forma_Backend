# Forma — Shafeq AI Agent
## Milestone 4: Final Integration & Security Hardening

### Scope

This milestone completes the backend-first integration review and adds focused contract/security coverage. It does not add new AI action categories and does not change database schema.

### Backend review and changes

- Added `CoachConversationWorkoutActionTest` to exercise the actual `CoachConversationService` generation paths through its provider-neutral `AiGateway` boundary.
- Covered both supported workout proposal entry points:
  - `responseType=AUTO`: the response keeps ordered blocks and exposes the server-created action at `data.action`.
  - `responseType=WORKOUT_PLAN`: the response keeps workout fields at the root of `data` and nests the action at `data.action`.
- Covered the display-only behavior when workout-plan entitlement is disabled.
- Covered normal TEXT chat to ensure it does not create workout actions.
- Extended `WorkoutActionExecutionTest` to explicitly verify that a disabled current entitlement blocks execution, and that a downgraded/expired paid plan is evaluated using the current FREE entitlement.
- Reviewed existing confirmation logic: it already locks and reloads the user row, resolves `User.getEffectivePlan()`, checks the active `COACH_WORKOUT_PLAN` entitlement through `PlanEntitlementService.findEffective`, and refuses execution when not allowed. This was present in the supplied Milestone 2 baseline, so it was reinforced with tests rather than duplicated.
- Updated the API contract document with the explicit WORKOUT_PLAN response shape, Flutter mapping rules, and a manual acceptance sequence.

### Flutter review and changes

- `AiWorkoutPlanReply.fromJson` now reads the optional nested `data.action` field directly, matching the backend's explicit WORKOUT_PLAN contract.
- `AiWorkoutAction.fromJson` now accepts only a canonical UUID action ID, the existing action type, and one of the backend's four lifecycle states: `PENDING`, `APPLIED`, `REJECTED`, `EXPIRED`.
- Unknown statuses and malformed IDs are rejected rather than accidentally rendering action controls as though the action were still pending.
- Added model tests for the explicit WORKOUT_PLAN contract and strict lifecycle parsing.

### Files created

Backend:
- `src/test/java/com/ft/forma/service/CoachConversationWorkoutActionTest.java`

### Files modified

Backend:
- `src/test/java/com/ft/forma/service/coach/action/WorkoutActionExecutionTest.java`
- `docs/SHAFEQ_AGENT_MILESTONE_1_API.md`

Flutter:
- `lib/models/ai_structured_models.dart`
- `test/ai_structured_models_test.dart`

### Database

No new migration is required. Keep migration `027_coach_workout_actions.sql` applied in Supabase.

### Validation status

The execution environment used to prepare this patch has Java 21 but does not have Maven, Maven Wrapper, Flutter, or Dart installed. Therefore, the new/updated tests have not been executed here. The user confirmed completing the Milestone 3 follow-up, but did not include the exact final output in that message. The additional Milestone 4 Dart tests still need to be run. No new test pass is claimed.

### Commands to run

Backend, from the Spring Boot project root:

```powershell
.\mvnw.cmd clean test
```

Flutter, from the Flutter project root:

```powershell
dart format lib/models/ai_structured_models.dart test/ai_structured_models_test.dart
flutter analyze
flutter test
```

### Manual end-to-end acceptance

See `docs/SHAFEQ_AGENT_MILESTONE_1_API.md`, section `Final manual acceptance sequence`. It covers AUTO and explicit workout-plan requests, apply, duplicate confirmation, reject, expiration, entitlement downgrade between proposal and confirmation, and cross-user access denial.

### Deployment decision

Do not deploy until both suites pass and the manual acceptance checks pass against a test account and non-production data. Then deploy the backend first, verify the response contracts, and only then ship the Flutter build.
