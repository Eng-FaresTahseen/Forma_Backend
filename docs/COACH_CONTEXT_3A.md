# Coach user context (Milestone 3A)

No endpoint, request or response changed. Only the text placed in the AI system prompt changed
(`CoachContextBuilder`, used by `CoachService.ask` and `CoachConversationService.systemPrompt`).

## What the AI receives (per request, read fresh from the database, never cached)
| Block | Included when | Content |
|---|---|---|
| TODAY | always | weekday + UTC date, and the date of "yesterday" |
| PROFILE | always | first name only, goal, gender, age (from birth date), latest weight (latest weight log, else profile weight), height, days/week, experience, equipment; "NOT RECORDED BY THE APP: activity level, dietary preferences, body measurements" |
| TARGET WEIGHT | PROGRESS topic | profile target weight |
| DAILY TARGETS | broad or NUTRITION | protein / carbs / fat / water, plus kcal derived from macros (4/4/9); the app stores no calorie target |
| TODAY SO FAR | NUTRITION | today's totals vs targets, kcal eaten / target / left (or "no entry yet - unknown, not zero") |
| RECENT NUTRITION LOGS | NUTRITION | last 7 days of daily totals, plus the days with no entry; note that individual meals are not stored |
| WEIGHT TREND | PROGRESS | last 60 days: entry count, first and last value, change |
| PLAN + SCHEDULED TODAY | broad or WORKOUT | current plan (day names, exercises x sets) and today's plan day, or rest day |
| WORKOUT ADHERENCE | broad or WORKOUT | sessions in last 7 and 30 days vs the profile's days/week, today's session logged or not, last session |
| RECENT WORKOUTS | broad or WORKOUT | sessions of the last 7 days (max 7): date, day name, duration, per exercise set count and best set |

"Broad" = the message matched no topic keyword. Topic keywords now also include session, streak,
consisten(t), adheren(ce) (workout) and kcal (nutrition).

## Rules
- The user id is always the authenticated user's (passed down from the controller); no query takes another id.
- Never sent: email, password hash, tokens, subscription/payment data, support tickets, last name.
- Missing = "unknown" / "not recorded" / "no entry"; never 0.
- Each block runs in its own short read-only transaction (released before the AI call). If a block fails, that
  block becomes "<NAME>: unavailable right now" and the request continues; only the exception class name is logged.
- The conversation summary stays below the context and is still marked as never overriding it.
- Days are UTC days (existing behaviour of the logs); a user far from UTC may see "today" shift near midnight.

## Not available in the backend (so not sent, not invented)
Activity level, dietary preferences/restrictions, individual meals/foods, body measurements.
