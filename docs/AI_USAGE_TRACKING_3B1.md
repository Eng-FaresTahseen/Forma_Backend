# AI usage tracking (Milestone 3B-1)

One row in `ai_usage_event` per **provider attempt** (retry and fallback included).

## Identity
- `operation_id` - generated in `AiRouter.generate` (one per logical AI call). Retries/fallbacks share it. A user-level retry or a scheduler re-run is a new operation.
- `attempt_seq` - 1-based, counts every provider call. Unique key `(operation_id, attempt_seq)` (`uk_ai_usage_op_attempt`); the recorder also checks `existsBy...` first, so a replay stores nothing.
- A Gemini call that rotates over several keys inside the adapter is ONE attempt (failed key tries are not billed and are not separately visible).

## Fields
| column | meaning |
|---|---|
| `input_tokens`, `output_tokens` (legacy, NOT NULL) | provider numbers when `usage_accuracy='ACTUAL'`; **0 otherwise (not usage)** |
| `total_tokens`, `cached_input_tokens` | as reported, NULL = not reported |
| `usage_accuracy` | ACTUAL / ESTIMATED / UNKNOWN; NULL = row written before 3B-1 |
| `attempt_status` | SUCCESS / RATE_LIMITED / FAILED (`failure_kind` keeps detail; timeouts are TRANSIENT/FAILED, not distinguishable) |
| `resolved_model` | model the provider says served the call; `model` stays the requested one |
| `provider_request_id` | OpenAI-style `id` / Gemini `responseId` |

ACTUAL = provider reported both input and output. Partial reports -> UNKNOWN (reported fields kept). Nothing is estimated by the backend.

## Parsing (`ai/provider/UsageParsers`)
- Groq / OpenRouter: `usage.prompt_tokens`, `completion_tokens`, `total_tokens`, `prompt_tokens_details.cached_tokens`; `id`; `model`. Total kept as reported, never recomputed.
- Gemini: `usageMetadata.promptTokenCount`, `candidatesTokenCount`, `thoughtsTokenCount`, `totalTokenCount`, `cachedContentTokenCount`; `responseId`; `modelVersion`. **output = candidates + thoughts** (thinking is billed as output). Missing candidates counts as 0 only if prompt and (candidates or total) are present.
- A 2xx answer that fails (empty/blocked) keeps the usage the vendor reported (`AiProviderException.usage()`). HTTP errors: UNKNOWN.
- Behaviour change: Gemini `output_tokens` now includes thinking tokens (previously candidates only).

## User endpoint
`GET /api/coach/usage` keeps `plan`, `remaining`, `dailyLimit` (MESSAGE counts, unchanged) and adds `tokens` (informational; null if the lookup fails): `period` ("TODAY" in `coach.quota-timezone`), `periodStart/End`, `inputTokens`, `outputTokens`, `totalTokens` (ACTUAL attempts only; total = provider total else input+output), `attemptsWithActualUsage`, `attemptsWithoutActualUsage`. All AI features, own rows only. There is no token percentage or token limit.

## Not in 3B-1
No prices, cost, budgets, plan changes. Provider-billed cost fields (e.g. OpenRouter `usage.cost`) are not stored.
