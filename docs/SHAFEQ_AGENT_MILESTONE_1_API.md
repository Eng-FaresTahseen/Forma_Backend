# Shafeq AI Agent — Milestone 1 API Contract

## Scope

Milestone 1 creates and persists a pending workout proposal. It does **not** modify `workout_plans`, `workout_days`, `workout_exercises`, or `workout_sets`.

## Chat response

The existing `POST /api/coach/chat` response shape remains unchanged. For an AUTO response containing an actionable workout widget, the server adds `data.action`:

```json
{
  "reply": "I've prepared this plan for you. Review the details below:",
  "plan": "PRO",
  "remaining": 19,
  "dailyLimit": 20,
  "type": "AUTO",
  "data": {
    "blocks": [
      {
        "type": "WORKOUT_PLAN",
        "text": null,
        "data": {
          "title": "Push Day",
          "goal": "Strength",
          "days": [
            {
              "name": "Monday - Push",
              "focus": "Chest",
              "dayNumber": 2,
              "exercises": [
                {
                  "name": "Bench Press",
                  "sets": 3,
                  "reps": "8-12",
                  "targetReps": 8,
                  "restSeconds": 90,
                  "notes": null
                }
              ]
            }
          ],
          "notes": []
        }
      }
    ],
    "action": {
      "id": "<uuid>",
      "type": "ADD_WORKOUT_TO_EXISTING_PLAN",
      "status": "PENDING",
      "createdAt": "<ISO-8601 instant>",
      "expiresAt": "<ISO-8601 instant>",
      "payload": {
        "title": "Push Day", "goal": "Strength",
        "days": [{ "name": "Monday - Push", "focus": "Chest", "dayNumber": 2,
          "exercises": [{ "name": "Bench Press", "sets": 3, "reps": "8-12", "targetReps": 8, "restSeconds": 90, "notes": null }] }],
        "notes": []
      }
    }
  },
  "blocks": [
    { "type": "WORKOUT_PLAN", "text": null, "data": { "title": "Push Day", "goal": "Strength", "days": [], "notes": [] } }
  ]
}
```

The example is illustrative. `blocks` at the top level contains the same ordered chat content blocks as before; action metadata is currently nested in `data.action` to preserve the existing `ChatResponse` contract.

## Workout-day numbering

Backend convention, matching `WorkoutDay.dayNumber`:

- `0` = Saturday
- `1` = Sunday
- `2` = Monday
- `3` = Tuesday
- `4` = Wednesday
- `5` = Thursday
- `6` = Friday

## Action readiness

The backend creates an action only if:

- The user is entitled to receive the workout widget.
- The user already has a workout plan.
- Every proposed day has a unique `dayNumber` from 0 through 6.
- Every day has at least one exercise.
- Every exercise has a name, sets count, and integer `targetReps`.
- `targetReps` is consistent with `reps` when `reps` is supplied as an exact number or numeric range.

A valid display-only workout widget can still be returned without `data.action` when it is not execution-ready. This is intentional: the server must not invent a day or a rep target.

## Lifecycle

Milestone 1 creates only `PENDING` actions. The lifecycle enum reserves `APPLIED`, `REJECTED`, and `EXPIRED` for Milestone 2. The default pending lifetime is 24 hours, configurable with `coach.actions.pending-ttl-hours` (clamped to 1–168 hours).

## Ownership and persistence

The authenticated JWT subject is the only source of `user_id`. The model cannot provide or override it. The proposal is stored in `coach_workout_action.payload_json`. The action table does not have a user-supplied foreign key and follows the existing AI/conversation persistence convention.

## Milestone 2 requirements

Milestone 2 must expose authenticated action confirmation/rejection operations, verify ownership and expiration, revalidate the stored payload, and execute additions through the existing workout business rules in one transaction. It must use the stored proposal, not trust a replacement payload supplied by Flutter.

## Milestone 2 — Action retrieval and execution

All action endpoints require the normal Forma access token. The user identity is taken exclusively from the JWT subject. No request body is accepted for confirmation, so Flutter cannot replace or alter the stored proposal.

### Retrieve an action

`GET /api/coach/actions/{actionId}`

Returns the action metadata and its original validated proposal. The action must belong to the authenticated user; an unknown or foreign action returns `404`. If a pending action has reached `expiresAt`, the backend changes its status to `EXPIRED` and returns that status.

### Confirm an action

`POST /api/coach/actions/{actionId}/confirm`

No request body.

Success (`200`):

```json
{
  "action": {
    "id": "<uuid>",
    "type": "ADD_WORKOUT_TO_EXISTING_PLAN",
    "status": "APPLIED",
    "createdAt": "<ISO-8601 instant>",
    "expiresAt": "<ISO-8601 instant>",
    "payload": { "title": "Push Day", "goal": "Strength", "days": [], "notes": [] }
  },
  "workoutPlan": {
    "name": "My Existing Plan",
    "days": []
  }
}
```

An expired action returns `410 Gone` with the same response envelope, `action.status = EXPIRED`, and `workoutPlan = null`. A rejected action returns `409 Conflict`. Unknown/foreign actions return `404`.

Confirmation is idempotent. The backend locks the action row while confirming/rejecting. The first successful confirmation appends the stored proposal to the user's existing plan and sets `APPLIED` in the same transaction. Repeated confirmation returns the current workout plan without appending the proposal again. The request cannot supply a replacement payload.

### Reject an action

`POST /api/coach/actions/{actionId}/reject`

No request body. A pending action becomes `REJECTED` and the response is its `WorkoutActionData`. Repeating rejection is idempotent. An expired action returns `410 Gone` with status `EXPIRED`. An already-applied action returns `409 Conflict`.

### Append semantics and existing workout model limitations

- Proposed exercises are appended to their corresponding backend-numbered weekdays. Existing plan name, description, days, exercises, and sets are preserved.
- If the target weekday does not exist, it is created. Day names are recalculated using the existing `DayNamer` rules.
- The existing workout domain stores integer reps and weight per set, but does not currently store rest periods. On apply, `targetReps` is repeated for the proposed number of sets and weight is initialized to `0.00 kg` because the AI has no verified user lifting weight. `restSeconds`, proposal notes, and focus text remain in the action proposal but are not persisted to the existing workout-plan tables.
- The existing workout-plan entity does not have a per-plan title update path in this operation, so the current plan name/description are not overwritten by the AI proposal.

## Milestone 2 lifecycle

```text
PENDING --confirm--> APPLIED
PENDING --reject--> REJECTED
PENDING --expiresAt reached--> EXPIRED
```

`APPLIED`, `REJECTED`, and `EXPIRED` are terminal states. Only a `PENDING` action can transition. A pessimistic database row lock serializes concurrent confirm/reject calls, while the action transition and workout-plan additions share one transaction.
