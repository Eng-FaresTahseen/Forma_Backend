-- Milestone 3B-3: shared provider / platform spend protection.
-- Hibernate (ddl-auto=update) creates both tables from the entities AiSpendPeriod / AiSpendReservation;
-- use this file only to apply by hand. Safe to run twice. USD, provider inference spend only.

-- One row per scope (GROQ | OPENROUTER | GEMINI | ALL) and budget window.
-- committed spend = reserved_usd (in flight) + settled_usd (spent). Ceilings live in configuration, not here.
CREATE TABLE IF NOT EXISTS ai_spend_period (
    scope              VARCHAR(16)   NOT NULL,
    period_type        VARCHAR(8)    NOT NULL,           -- DAILY | MONTHLY
    period_start       DATE          NOT NULL,           -- local date (budget time zone) of the first day of the window
    reserved_usd       NUMERIC(20,10) NOT NULL DEFAULT 0,
    settled_usd        NUMERIC(20,10) NOT NULL DEFAULT 0,
    overrun_usd        NUMERIC(20,10) NOT NULL DEFAULT 0, -- actual spend above what was reserved (included in settled_usd)
    unknown_cost_count BIGINT        NOT NULL DEFAULT 0,
    denied_count       BIGINT        NOT NULL DEFAULT 0,
    warn_level         INTEGER       NOT NULL DEFAULT 0, -- highest threshold percent already alerted; 100 = hard stop
    first_hard_stop_at TIMESTAMP(6) WITH TIME ZONE,
    updated_at         TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    PRIMARY KEY (scope, period_type, period_start)
);

CREATE TABLE IF NOT EXISTS ai_spend_reservation (
    id            UUID          PRIMARY KEY,
    operation_id  UUID          NOT NULL,
    attempt_seq   INTEGER       NOT NULL,
    provider      VARCHAR(16)   NOT NULL,
    model         VARCHAR(120)  NOT NULL,
    status        VARCHAR(12)   NOT NULL,                -- RESERVED | SETTLED | RELEASED
    reserved_usd  NUMERIC(20,10) NOT NULL,
    actual_usd    NUMERIC(20,10),
    overrun_usd   NUMERIC(20,10),
    unknown_cost  BOOLEAN       NOT NULL DEFAULT FALSE,
    resolution    VARCHAR(40),
    daily_start   DATE          NOT NULL,
    monthly_start DATE          NOT NULL,
    created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    expires_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    settled_at    TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT uk_ai_spend_res_attempt UNIQUE (operation_id, attempt_seq)
);
CREATE INDEX IF NOT EXISTS idx_ai_spend_res_status_expiry ON ai_spend_reservation (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_ai_spend_res_created       ON ai_spend_reservation (created_at);
