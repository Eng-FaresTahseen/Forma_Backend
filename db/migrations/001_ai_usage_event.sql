-- Milestone 1: AI provider usage log.
-- The app uses spring.jpa.hibernate.ddl-auto=update, so Hibernate creates this table by
-- itself on first start. This file documents the schema (and can be run by hand if ddl-auto
-- is ever switched off). Safe to run more than once.
CREATE TABLE IF NOT EXISTS ai_usage_event (
    id            uuid         PRIMARY KEY,
    user_id       uuid,
    plan          varchar(16)  NOT NULL,
    feature       varchar(32)  NOT NULL,
    provider      varchar(16)  NOT NULL,
    model         varchar(120) NOT NULL,
    capability    varchar(16)  NOT NULL,
    success       boolean      NOT NULL,
    failure_kind  varchar(24),
    input_tokens  integer      NOT NULL,
    output_tokens integer      NOT NULL,
    latency_ms    bigint       NOT NULL,
    created_at    timestamptz  NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_ai_usage_created        ON ai_usage_event (created_at);
CREATE INDEX IF NOT EXISTS idx_ai_usage_user_created   ON ai_usage_event (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_ai_usage_provider_model ON ai_usage_event (provider, model, created_at);
