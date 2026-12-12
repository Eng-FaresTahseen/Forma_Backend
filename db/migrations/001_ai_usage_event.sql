-- Milestone 1: AI provider usage log (one row per provider attempt).
-- Hibernate (ddl-auto=update) creates this table automatically at startup.
-- Use this file only if you prefer to create it by hand. Safe to run twice.
CREATE TABLE IF NOT EXISTS ai_usage_event (
    id            UUID         PRIMARY KEY,
    user_id       UUID,
    plan          VARCHAR(16)  NOT NULL,
    feature       VARCHAR(32)  NOT NULL,
    provider      VARCHAR(16)  NOT NULL,
    model         VARCHAR(120) NOT NULL,
    capability    VARCHAR(16)  NOT NULL,
    success       BOOLEAN      NOT NULL,
    failure_kind  VARCHAR(24),
    input_tokens  INTEGER      NOT NULL,
    output_tokens INTEGER      NOT NULL,
    latency_ms    BIGINT       NOT NULL,
    created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_ai_usage_created        ON ai_usage_event (created_at);
CREATE INDEX IF NOT EXISTS idx_ai_usage_user_created   ON ai_usage_event (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_ai_usage_provider_model ON ai_usage_event (provider, model, created_at);
