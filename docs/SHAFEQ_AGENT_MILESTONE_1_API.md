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
