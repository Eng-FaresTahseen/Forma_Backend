# AI cost accounting (Milestone 3B-2)

Per-attempt **provider inference cost** in USD, stored on `ai_usage_event` next to the 3B-1 token counts. Token usage and spend are separate: equal tokens on different models are not equal cost. Fees, taxes, FX, store/payment commissions, hosting and support are NOT in these numbers.

## Models that can actually be selected (from `application.properties` / `AiConfig` defaults)
| provider | model ID | when | price status |
|---|---|---|---|
| GROQ | `llama-3.1-8b-instant` | FREE route, 1st | **UNKNOWN** - Groq docs list "ContactSales"/Enterprise, no public $ |
| GROQ | `llama-3.3-70b-versatile` | PREMIUM route, 2nd | **UNKNOWN** - same |
| GEMINI | `gemini-3.5-flash-lite` (`coach.model`) | FREE 2nd / PREMIUM 1st | verified, see below |
| GEMINI | `coach.premium.model` (empty by default; docs suggest `gemini-3.5-flash`) | optional | **UNKNOWN** - not found on the pricing page excerpt read |
| OPENROUTER | `meta-llama/llama-3.3-70b-instruct:free` | last fallback | verified $0 (listed Free) |
Routes can be overridden by env (`AI_ROUTE_*`, `AI_GROQ_*`, `COACH_MODEL`...): any model without a price version is UNKNOWN. Groq (provider) is not Grok (xAI); nothing here routes to Grok.

## Verified prices (USD per 1M tokens, checked 2026-12-13)
- Gemini `gemini-3.5-flash-lite`, paid Standard tier: input $0.30 (text/image/video/audio), output $2.50 **including thinking**, context-cache read $0.03 (+ $1.00/1M tokens/hour storage, not modelled). Source: https://ai.google.dev/gemini-api/docs/pricing (redirects to aistudio.google.com/docs/pricing). A free tier exists: if the key is free-tier the real spend is 0 and the calculated figure is an upper bound.
- OpenRouter `meta-llama/llama-3.3-70b-instruct:free`: $0 / $0. Source: https://openrouter.ai/meta-llama/llama-3.3-70b-instruct:free (no free-tier limits stated on the page; the paid non-`:free` listing is $0.10/$0.32 and is NOT used).
- Groq: https://console.groq.com/docs/models and the per-model pages show no dollar price for the two Llama models. No price was invented. Add a verified row (billing-faqs / Groq pricing page / your invoice) when available.
Fetch caveat: the fetch tool served stored copies (Groq models 2026-12-12, OpenRouter usage docs 2026-11-05); re-verify before relying on them financially.

## Provider-reported cost
- OpenRouter documents `usage.cost` ("total amount charged to your account", in credits; assumed 1 credit = 1 USD) and, for BYOK (`is_byok=true`), `usage.cost_details.upstream_inference_cost`. Parsed only in the OpenRouter adapter -> `TokenUsage.providerCostUsd`.
- Groq and Gemini: no documented billed-cost field in their responses; never assumed.

## Formula (BigDecimal, exact)
`uncached = input - cached` (cached is a subset of input; clamped to input)
`cost = uncached x inRate/1e6 + cached x cachedRate/1e6 + output x outRate/1e6`
No cached rate -> cached billed as input. VISION + `vision_input_per_1m` set -> that rate replaces the input rate. Output already includes thinking tokens (3B-1). Stored at scale 10.

## Status semantics (`cost_status`)
| status | meaning |
|---|---|
| PROVIDER_REPORTED | provider's own billed cost (wins over calculation; the calculation is still kept in `calculated_cost_usd` when possible) |
| CALCULATED | ACTUAL tokens x price version (an explicit $0 price is CALCULATED 0) |
| UNKNOWN | no price, no usage on a successful attempt, or only ESTIMATED usage. `cost_usd` NULL. **Policy: unknown is never zero.** Reports count these separately; 3B-3 must treat them as potentially billable. |
| NO_USAGE | failed attempt, provider reported no usage; presumed unbilled (unverified) |
| NULL | written before 3B-2 |
Failed attempts that did report usage (blocked/empty 2xx answers) are costed normally.

## Immutability
The event stores `price_version`, the three applied rates and the billed token counts. Price rows (`ai_model_price`) are append-only by convention: close the old version with `effective_to`, insert a new version (new `version` string, `effective_from` = change time). Old events never change. Lookup: resolved model first, then requested model; enabled + effective window only; USD only (no FX). A lookup error = UNKNOWN.

## Updating prices safely
Insert a new row via SQL (see `db/migrations/011_ai_cost_accounting.sql` for the shape) after verifying on the official page; do not edit existing rows. `AiPriceSeeder` inserts only missing default versions at startup and never updates. No admin API in this phase.

## Aggregates (internal, admin-only; no endpoint)
`AiCostReportService`: `byProviderModel`, `byFeature`, `byUser`, `byDay`, `byMonth` (UTC), `total` over `[from,to)`. Each `CostBucket` has providerReported, calculated, `knownCostUsd` (floor), unknown and no-usage attempt counts, ACTUAL input/output tokens. Not exposed to user APIs.

## Illustrative workload (not an average)
100 requests/month x 2,000 in / 500 out on `gemini-3.5-flash-lite` paid rates: 200,000 x $0.30/1M = $0.060 + 50,000 x $2.50/1M = $0.125 = **$0.185**, before retries/thinking variance. Groq: unknown. Not a margin or profitability claim.
