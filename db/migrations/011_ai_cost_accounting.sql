-- Milestone 3B-2: model price catalogue + per-attempt cost columns.
-- Hibernate (ddl-auto=update) creates all of this and AiPriceSeeder inserts the verified prices;
-- use this file only to apply by hand. Safe to run twice. USD, provider inference spend only.
CREATE TABLE IF NOT EXISTS ai_model_price (
    id                  UUID PRIMARY KEY,
    provider            VARCHAR(16)   NOT NULL,
    model               VARCHAR(120)  NOT NULL,
    version             VARCHAR(40)   NOT NULL,
    input_per_1m        NUMERIC(20,8) NOT NULL,
    cached_input_per_1m NUMERIC(20,8),
    vision_input_per_1m NUMERIC(20,8),
    output_per_1m       NUMERIC(20,8) NOT NULL,
    currency            VARCHAR(3)    NOT NULL,
    effective_from      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    effective_to        TIMESTAMP(6) WITH TIME ZONE,
    source_url          VARCHAR(300),
    verified_on         DATE,
    enabled             BOOLEAN       NOT NULL,
    notes               VARCHAR(300),
    CONSTRAINT uk_ai_model_price_version UNIQUE (provider, model, version)
);

-- Verified 2026-12-13 (official pages; see docs/AI_COST_ACCOUNTING_3B2.md). Groq llama models: no public price -> intentionally absent.
INSERT INTO ai_model_price (id, provider, model, version, input_per_1m, cached_input_per_1m, vision_input_per_1m, output_per_1m,
                            currency, effective_from, source_url, verified_on, enabled, notes)
VALUES (gen_random_uuid(), 'GEMINI', 'gemini-3.5-flash-lite', '2026-12-13', 0.30, 0.03, NULL, 2.50, 'USD',
        '2026-12-13T00:00:00Z', 'https://ai.google.dev/gemini-api/docs/pricing', '2026-12-13', TRUE,
        'Paid standard tier; output includes thinking; upper bound if the key is free-tier.'),
       (gen_random_uuid(), 'OPENROUTER', 'meta-llama/llama-3.3-70b-instruct:free', '2026-12-13', 0, NULL, NULL, 0, 'USD',
        '2026-12-13T00:00:00Z', 'https://openrouter.ai/meta-llama/llama-3.3-70b-instruct:free', '2026-12-13', TRUE,
        'Listed Free by OpenRouter; usage.cost takes precedence when returned.')
ON CONFLICT (provider, model, version) DO NOTHING;

ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS cost_status              VARCHAR(20);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS cost_usd                 NUMERIC(20,10);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS provider_cost_usd        NUMERIC(20,10);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS calculated_cost_usd      NUMERIC(20,10);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS price_version            VARCHAR(40);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS rate_input_per_1m        NUMERIC(20,8);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS rate_cached_input_per_1m NUMERIC(20,8);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS rate_output_per_1m       NUMERIC(20,8);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS billed_input_tokens      INTEGER;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS billed_cached_tokens     INTEGER;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS billed_output_tokens     INTEGER;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS costed_at                TIMESTAMP(6) WITH TIME ZONE;
