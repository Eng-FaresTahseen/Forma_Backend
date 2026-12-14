# AI quota integration & usage API (3C-2E)

## Where it lives
`QuotaEnforcingAiGateway` is the `@Primary` `AiGateway`. Chain: feature service -> quota gateway -> `ScheduledAiGateway` -> `AiRouter` -> providers. Services only know `AiGateway`, so no endpoint can skip quota.

## Integrated operations (all via `AiGateway.generate`)
| Operation | Feature id | Entitlement field |
|---|---|---|
| Coach chat (`POST /api/coach/chat`, plain or conversation) | COACH_CHAT | coachAccess |
| Conversation summary (background) | COACH_SUMMARY | coachAccess |
| Structured workout plan (+ repair calls) | COACH_WORKOUT_PLAN | workoutPlanAccess |
| Structured nutrition plan (+ repair calls) | COACH_NUTRITION_PLAN | nutritionPlanAccess |
| Food image analysis (+ text repair) | FOOD_IMAGE_ANALYSIS | foodImageAccess |

Each `generate` call is one logical operation with its own reservation (a repair call is a real second provider call and is charged as such). A failed summary is swallowed by its caller as before.
`WorkoutPlanService` does not call AI (no integration needed).

## Lifecycle per operation
1. Estimate (below). 2. `reserve` (own transaction, committed; refusal throws before the queue and before any provider). 3. Delegate with the reservation's `operationId` (no transaction). 4. Router stores every attempt (3B). 5. `settle` on success; `settle(failedOperation=true)` when attempts were stored but none succeeded; `releaseUnused` when nothing was stored. Catch-all (`Throwable`) cleanup; the original exception is always rethrown.
If settlement itself fails the answer is still returned, nothing is released or marked settled; the reservation stays `RESERVED` and the reaper frees pending after the TTL. The ledger is derived from the stored events, so no usage is lost.

## Estimation
tokens = ceil(estimated input x `ai.quota.reserve-safety-factor`) + request `maxOutputTokens`; cost = sum over the first `ai.max-candidate-attempts` planned models of `SpendEstimator` worst case, x factor. Unpriced candidate -> cost null -> 3C-2C fallback (`ai.quota.fallback-reserve-usd`) or rejection. Zero-priced chain -> 1e-10 (a reservation must be positive). Under-estimates are recorded as overage by 3C-2D.

## Errors (all AI endpoints, shape `{status,error,message,timestamp,code,usage?}`)
| Situation | HTTP | `code` |
|---|---|---|
| Feature disabled / plan not entitled | 403 | AI_FEATURE_DISABLED |
| Token or cost allowance exhausted | 429 | AI_QUOTA_EXHAUSTED |
| Internal quota problem (e.g. unknown cost, no fallback) | 503 | AI_UNAVAILABLE |
| Unknown user | 401 | AI_UNAUTHORIZED |
`usage` (the `monthly` block below) is included on 403/429 when available. Messages never name providers, prices or money. Existing daily message limits (429 with their own message, no `code`) are unchanged.

## GET /api/coach/usage
Existing fields unchanged; new nullable `monthly`:
```json
{ "plan":"PRO","remaining":18,"dailyLimit":20,
  "tokens":{ "...": "unchanged 3B-1 block" },
  "monthly":{ "planCode":"PRO","planDisplayName":"Pro",
    "periodStart":"2026-12-01T00:00:00Z","periodEnd":"2027-01-01T00:00:00Z",
    "inputTokens":600,"outputTokens":300,"totalTokens":900,
    "monthlyTokenLimit":1000,"remainingTokens":100,"tokenUsagePercent":90.0,
    "tokensExhausted":false,"quotaExhausted":false,
    "features":{"COACH":"ENABLED","WORKOUT_PLAN":"LIMITED","NUTRITION_PLAN":"DISABLED","FOOD_IMAGE":"ENABLED"} } }
```
`tokenUsagePercent` = totalTokens / monthlyTokenLimit x 100, clamped 0..100, 0 without a limit (stored totals are never clamped). `quotaExhausted` = tokens OR the internal budget used up (budget never shown). Current calendar month only (ledger period), refreshed from usage events; only the authenticated user's data (no user-id parameter).

## Flutter impact
Additive only: old fields keep names and meaning; ignore `monthly` and `code` and nothing breaks. Recommended: show `monthly.tokenUsagePercent`, and handle 429/403 with `code` AI_QUOTA_EXHAUSTED / AI_FEATURE_DISABLED (do not retry automatically; 429 `AI_QUOTA_EXHAUSTED` differs from the daily-limit 429, which has no `code`).
