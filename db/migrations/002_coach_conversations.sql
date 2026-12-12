-- Milestone 2A: persistent AI-coach conversations.
-- Hibernate (ddl-auto=update) creates these tables automatically at startup.
-- Use this file only to create them by hand. Safe to run twice. No foreign keys (like ai_usage_event).
CREATE TABLE IF NOT EXISTS coach_conversation (
    id                  UUID         PRIMARY KEY,
    user_id             UUID         NOT NULL,
    title               VARCHAR(120),
    archived            BOOLEAN      NOT NULL,
    summary             TEXT,
    summary_through_seq BIGINT       NOT NULL,
    last_seq            BIGINT       NOT NULL,
    message_count       INTEGER      NOT NULL,
    created_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at          TIMESTAMP(6) WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_coach_conv_user_updated ON coach_conversation (user_id, archived, updated_at);

CREATE TABLE IF NOT EXISTS coach_message (
    id                UUID         PRIMARY KEY,
    conversation_id   UUID         NOT NULL,
    seq               BIGINT       NOT NULL,
    role              VARCHAR(16)  NOT NULL,
    response_type     VARCHAR(24)  NOT NULL,
    content           TEXT         NOT NULL,
    payload_json      TEXT,
    client_message_id VARCHAR(64),
    reply_to_seq      BIGINT,
    created_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_coach_msg_conv_seq    UNIQUE (conversation_id, seq),
    CONSTRAINT uk_coach_msg_conv_client UNIQUE (conversation_id, client_message_id)
);
CREATE INDEX IF NOT EXISTS idx_coach_msg_conv_seq ON coach_message (conversation_id, seq);
