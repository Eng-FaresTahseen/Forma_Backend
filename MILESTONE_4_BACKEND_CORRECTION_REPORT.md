# Milestone 4 Backend Correction Report

## Why this correction is required

The previous Milestone 4 backend ZIP added tests and documentation that referenced two implementation changes which were not actually included in its production sources:

1. `ActionableWorkoutPlanData` was referenced by `CoachConversationWorkoutActionTest` but did not exist in `StructuredDtos`.
2. `WorkoutActionExecutionTest` constructed `WorkoutActionService` with entitlement/user/profile dependencies, but the production service still had its old four-argument constructor and did not perform the promised current-entitlement check.

The compiler errors reported by the user are therefore genuine inconsistencies in the previous patch, not local environment problems.

## Production changes in this correction

- Added `ActionableWorkoutPlanData`, retaining the canonical workout fields at the root and exposing the server-created `action` beside them.
- Updated the explicit `WORKOUT_PLAN` generation path to persist and return a pending action when the feature entitlement is currently allowed and the proposal passes action validation.
- Kept the normal display-only workout response when no executable action can be created.
- Updated `StructuredOutputParser.fromJson` to restore the nested action when a persisted `WORKOUT_PLAN` response is replayed.
- Updated `StructuredTextRenderer` to render actionable workout plans through their normal workout fields.
- Expanded `WorkoutActionService` dependencies to use `UserRepository`, `ProfileRepository`, and `PlanEntitlementService`.
- Before applying a still-pending action, the service locks and reloads the authenticated user's row, evaluates `User.getEffectivePlan()`, and checks the current effective `COACH_WORKOUT_PLAN` entitlement. `LIMITED` remains allowed, matching the existing `FeatureAccess.isAllowed()` convention.
- Action proposals are checked against the current `ExerciseCatalog` and profile equipment both when created and immediately before confirmation. A profile-less user uses the same `FULL_GYM` fallback already used by `WorkoutPlanService.alternatives`.
- Updated the Milestone 1 service test constructor and changed its generic exercise label to the canonical catalog entry `Barbell Bench Press`.
- Added a focused test that an unsupported exercise/equipment combination is not persisted as an actionable proposal.
- Added explicit WORKOUT_PLAN action serialization/replay coverage to the conversation service test.

## Files

Modified production files:
- `src/main/java/com/ft/forma/dto/StructuredDtos.java`
- `src/main/java/com/ft/forma/logic/StructuredOutputParser.java`
- `src/main/java/com/ft/forma/logic/StructuredTextRenderer.java`
- `src/main/java/com/ft/forma/service/CoachConversationService.java`
- `src/main/java/com/ft/forma/service/coach/action/WorkoutActionService.java`

Modified tests:
- `src/test/java/com/ft/forma/service/CoachConversationWorkoutActionTest.java`
- `src/test/java/com/ft/forma/service/coach/action/WorkoutActionServiceTest.java`

`WorkoutActionExecutionTest` from the previous Milestone 4 patch now matches the expanded production constructor and expected entitlement/equipment behavior; it does not need another edit.

## Database and API

- No database migration is required.
- No endpoint paths or confirmation request bodies change.
- Explicit `responseType=WORKOUT_PLAN` returns the regular plan fields at the root of `data`, with an optional nested server-generated `data.action`.
- AUTO behavior remains `data.action` beside the ordered chat blocks.

## Validation status

The local preparation environment has Java 21 but no Maven executable, Maven Wrapper, or populated Maven dependency cache. Therefore the backend test suite was not executable here. The changes were reviewed against the source tree and the two reported compiler errors are directly addressed, but compilation/test success must be confirmed in the user's project.

Run:

```powershell
.\mvnw.cmd clean test
```

Do not deploy until this command succeeds.
