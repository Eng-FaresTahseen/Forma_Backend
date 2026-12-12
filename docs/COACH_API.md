# Coach API (Milestone 1 + 2A + 2B)

All endpoints need `Authorization: Bearer <JWT>`. The user is always the signed-in user; a user id is never
sent by the client. Errors use the existing shape `{"message": "...", "errors": {...}}`.

## Compatibility
`POST /api/coach/chat` with the old body `{"message","history"}` behaves exactly as before and answers
`{"reply","plan","remaining","dailyLimit"}` (plus new fields, see below, which old apps ignore).
`GET /api/coach/usage` is unchanged. New request fields are all optional. New response fields are additive.

## Response contract
```json
{
  "reply": "plain-text version of the answer (always present)",
  "plan": "FREE | PREMIUM",
  "remaining": 7,
  "dailyLimit": 10,
  "conversationId": "uuid or null (null = nothing was saved)",
  "messageId": "uuid of the saved coach message, or null",
  "type": "TEXT | WORKOUT_PLAN | NUTRITION_PLAN",
  "data": null
}
```
`type` is the discriminator. `data` is `null` for `TEXT`; otherwise it matches `type`.
`FOOD_ANALYSIS` is reserved for Milestone 2B: a request for it now returns 400 "Food analysis is not available yet.".
A blocked (safety) request returns `type: "TEXT"` with the friendly refusal, even if a plan was requested.

### data for WORKOUT_PLAN
```json
{ "title": "Push / Pull", "goal": null,
  "days": [ { "name": "Day 1 - Push", "focus": "Chest",
              "exercises": [ { "name": "Bench press", "sets": 3, "reps": "8-12", "restSeconds": 90, "notes": null } ] } ],
  "notes": ["Warm up first"] }
```
1-7 days, 1-12 exercises per day, sets 1-10, restSeconds 0-600 (seconds). `reps` is text (may be a range).
Unknown values are `null`; they are never invented.

### data for NUTRITION_PLAN
```json
{ "title": "Cutting day", "caloriesKcal": 2000, "proteinGrams": 150, "carbsGrams": 200, "fatGrams": 67,
  "meals": [ { "name": "Breakfast", "caloriesKcal": 450, "notes": null,
               "items": [ { "food": "Oats", "quantity": 80, "unit": "g", "caloriesKcal": 300 } ] } ],
  "notes": [] }
```
1-8 meals, 1-12 foods per meal, every quantity has a `unit`, calories (kcal) and macros (grams) must roughly agree (4/4/9).

A plan is **never saved** as the user's workout/nutrition plan by these endpoints. The app must show it and,
if the user agrees, call the existing workout / nutrition APIs.

## Endpoints
| Method / path | Body | Answer |
|---|---|---|
| `POST /api/coach/chat` | `{message (<=2000), history? (<=20 {role:user\|coach,text}), conversationId?, responseType?, clientMessageId? (<=64)}` | Response contract above. No `conversationId` and TEXT = legacy stateless path. No `conversationId` and a plan type = answered but not saved. With `conversationId` = saved turn (history ignored). |
| `POST /api/coach/conversations` | `{title? (<=120)}` or no body | 201 `ConversationDto` |
| `GET /api/coach/conversations?archived=false&page=0&size=20` | - | `ConversationDto[]`, newest activity first, size <= 50 |
| `GET /api/coach/conversations/{id}` | - | `ConversationDto` |
| `GET /api/coach/conversations/{id}/messages?before=<seq>&limit=30` | - | `MessagePageDto` (limit <= 50) |
| `POST /api/coach/conversations/{id}/messages` | `{message, responseType?, clientMessageId?}` | Response contract |
| `POST /api/coach/conversations/{id}/archive` / `unarchive` | - | `ConversationDto` |
| `DELETE /api/coach/conversations/{id}` | - | 204 (messages are deleted too) |

```json
// ConversationDto
{ "id": "uuid", "title": "How many sets...", "archived": false, "hasSummary": false,
  "messageCount": 4, "createdAt": "2026-12-12T10:00:00Z", "updatedAt": "2026-12-12T10:05:00Z" }
// MessagePageDto (messages oldest-first; pass nextBefore as ?before= for older ones)
{ "messages": [ { "id": "uuid", "seq": 3, "role": "user|coach", "type": "TEXT|WORKOUT_PLAN|NUTRITION_PLAN",
                  "content": "...", "data": null, "createdAt": "..." } ],
  "hasMore": true, "nextBefore": 3 }
```

## Rules
- **Ownership:** every lookup includes the JWT user id. Another user's conversation answers 404 "Conversation not found." (same as a missing one).
- **Quota:** one coach message per request (saved or not), reserved first, refunded on any failure. Summaries and repair attempts are free. Replaying the same `clientMessageId` returns the saved answer and charges nothing.
- **Retries:** send a fresh UUID as `clientMessageId` and resend it unchanged after a network error. A provider failure keeps the user message saved; the retry reuses it and never creates a second one or a second answer.
- **Context:** the newest `history-turns` messages of the plan go verbatim; older ones are folded into a stored summary (memory only, never a source of truth). Profile data is always sent; workout / nutrition / weight data only when the question or plan type is about it.
- **Limits:** 500 messages per conversation (then 409 "start a new one").
- **Errors:** 400 invalid body or FOOD_ANALYSIS requested through chat (it needs a photo: use the endpoint below), 404 unknown conversation, 409 conversation full, 429 daily limit or rate limit, 502 provider failed or plan could not be made valid, 503 busy / not available. No provider names, keys or raw provider messages are returned.
- **Rate limit:** `POST /api/coach/conversations/{id}/messages` shares the 20/min per user budget of `/api/coach/chat` (per instance).

## Food photo analysis (Milestone 2B) - Premium only
`POST /api/coach/food-analysis` - `multipart/form-data`, JWT required.

| Part | Required | Notes |
|---|---|---|
| `image` | yes | ONE file: JPEG, PNG or WebP. Validated from the real bytes (magic numbers); the declared `Content-Type` and the file extension must agree with them. Max `COACH_IMAGE_MAX_BYTES` (default 3,000,000 bytes). |
| `note` | no | Short text (<= 300 chars), e.g. "lunch at work". Treated as data, never as instructions. |

The plan is read from the database (`User.getEffectivePlan()`); nothing the app sends can change it.

```json
// 200 FoodAnalysisResponse
{ "reply": "Estimate from your photo - not a measurement.\n...",      // readable plain text, always says it is an estimate
  "plan": "PREMIUM",
  "remaining": 4, "dailyLimit": 5,                                      // the IMAGE quota, not the chat quota
  "type": "FOOD_ANALYSIS",
  "data": {
    "summary": "Chicken with rice",
    "items": [ { "name": "Grilled chicken", "portionDescription": "1 breast", "portionAmount": 150.0, "portionUnit": "g",
                 "caloriesKcal": 240, "proteinG": 45.0, "carbsG": 0.0, "fatG": 5.0 } ],
    "totals": { "caloriesKcal": 470, "proteinG": 49.0, "carbsG": 50.0, "fatG": 5.5 },   // computed by the server from the items
    "assumptions": ["Cooked with little oil"],
    "uncertainties": ["Real weight of the portions", "Sauce, if any"],
    "confidence": "MEDIUM",     // optional LOW|MEDIUM|HIGH: the model's rough self-rating, NOT a calibrated probability
    "isEstimate": true          // always true
  } }
```
`null` means unknown (never a guess). `GET /api/coach/food-analysis/usage` -> `{"plan","remaining","dailyLimit"}` (image quota, uses nothing).

**The photo is never stored** (memory only, dropped after the call) and **nothing is saved as a `NutritionLog`**: the app shows
the estimate, the user reviews and corrects it, and only then saves it through the existing nutrition API.

Order of checks (so a failed request never costs quota): plan (FREE -> 403) -> note length (400) -> image validation (400) ->
vision model configured (503) -> **quota reserved atomically** (429) -> model call (the router may try several vision models:
still ONE analysis) -> answer validated (an invalid answer gets at most `COACH_STRUCTURED_MAX_REPAIRS` text-only repair calls,
the photo is not re-sent, no extra quota). Any failure after the reservation refunds it exactly once.

| Status | When |
|---|---|
| 400 | no/empty `image`, unsupported or corrupt-looking content, MIME/extension mismatch, note too long |
| 401 | missing/invalid JWT |
| 403 | FREE plan (daily image limit 0) |
| 413 | upload larger than the multipart limit (rejected before the controller) |
| 415 | not `multipart/form-data` |
| 422 | the provider refused the photo (content safety block) |
| 429 | daily image limit used, or rate limit (5/min per user, per instance) |
| 502 | provider failed, or the answer could not be made valid |
| 503 | no vision model configured / busy |

Quota config: `COACH_IMAGE_FREE_DAILY` (0), `COACH_IMAGE_PREMIUM_DAILY` (5), day boundary = `COACH_QUOTA_TIMEZONE`. Usage rows use feature `FOOD_IMAGE_ANALYSIS`.
