# AI provider layer

```
CoachController -> CoachService (business: plan, quota, prompt, history)
                       |  AiRequest (vendor-neutral)
                       v
                    AiRouter  --- RoutingTable (plan x capability -> ordered provider:model)
                       |      --- ProviderHealthTracker (cooldowns)
                       |      --- AiUsageRecorder -> ai_usage_event (PostgreSQL)
                       v
                  AiProvider (Strategy)
       GeminiProvider | GroqProvider | OpenRouterProvider (Adapters over HttpTransport)
```
Vendor URLs, headers, JSON shapes, status codes and key handling exist only inside `ai/provider/*`.

## Patterns
- **Strategy**: `AiProvider` interface, one implementation per vendor, chosen by the router at run time.
- **Adapter**: each provider translates the neutral `AiRequest`/`AiResponse`/`FailureKind` to/from its vendor protocol.
  `GroqProvider` and `OpenRouterProvider` share `OpenAiCompatibleProvider`.
- `HttpTransport` is a seam so adapters are tested without a network.

## Routing
`AI_ROUTE_<FREE|PREMIUM>_<TEXT|VISION>` = comma list of `provider:model` (split at the first colon).
Defaults (when unset):
- FREE text: `groq:llama-3.1-8b-instant`, `gemini:<COACH_MODEL>`, `openrouter:meta-llama/llama-3.3-70b-instruct:free`
- PREMIUM text: `gemini:<COACH_PREMIUM_MODEL or COACH_MODEL>`, `groq:llama-3.3-70b-versatile`, `openrouter:...`
- Vision: derived from the text list, keeping only vision-capable models.
Providers without a key are skipped, so with only `GEMINI_API` set behaviour equals the old Gemini-only coach.
Model names are defaults, **not checked against live vendor APIs** — confirm them in each vendor's console.

## Capability identification
`CapabilityDetector`: heuristic by provider + model name (all `gemini*`; Groq `llama-4`/`vision`;
OpenRouter `vision`, `-vl`, `gemini`, `gpt-4o`, `claude`, `llama-4`, ...), plus `AI_VISION_MODELS`
override. Every model is TEXT-capable; vision-capable ones also carry VISION. Vision routes drop
non-vision models. No image requests are implemented yet.

## Fallback, retry, cooldown
| Failure | Action |
|---|---|
| `RATE_LIMITED` (429, or 200 with error code 429) | rest that model `AI_COOLDOWN_RATE_LIMIT_SECONDS` (or `Retry-After` if longer, capped 15 min), next model |
| `AUTH` (401/403/402, all Gemini keys rejected) | rest the whole provider `AI_COOLDOWN_AUTH_SECONDS` |
| `TRANSIENT` (timeout, network, 5xx) | one immediate retry (`AI_TRANSIENT_RETRIES`), then rest 10 s and move on |
| `BAD_REQUEST` (400/404, wrong model) | rest model 5 min, move on |
| `INVALID_RESPONSE` | move on |
| `BLOCKED` (safety) | stop; coach replies with its friendly refusal |
Resting models are tried last, not never. At most `AI_MAX_CANDIDATE_ATTEMPTS` candidates and
`AI_TOTAL_BUDGET_SECONDS` in total. Final errors: BUSY -> 503 "busy", MISCONFIGURED/NOT_CONFIGURED -> 503
"not available", FAILED -> 502 (same messages as before).

## Usage tracking
Every attempt writes one `ai_usage_event` row (user, plan, feature, provider, model, capability,
success, failure kind, tokens, latency). Write errors are swallowed. `AiUsageEventRepository.summarySince`
gives per provider/model totals for the Milestone 2 admin analytics.

## FREE / PREMIUM and quota (unchanged logic)
`User.getEffectivePlan()` -> `CoachPlans` limits -> `CoachQuotaService` (PostgreSQL upsert, reserve before
the call, refund on failure). `GET /api/coach/usage` and the response shape of `POST /api/coach/chat` are unchanged.
