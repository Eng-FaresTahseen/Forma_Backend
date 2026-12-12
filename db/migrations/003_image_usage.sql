-- Milestone 2B: daily food-photo analysis quota (separate from coach_usage).
-- Hibernate (ddl-auto=update) creates this table automatically at startup.
-- Use this file only to create it by hand. Safe to run twice. No foreign keys (like coach_usage).
-- gen_random_uuid() is built in on PostgreSQL 13+ (the same function coach_usage's upsert uses).
CREATE TABLE IF NOT EXISTS image_usage (
    id          UUID    PRIMARY KEY,
    user_id     UUID    NOT NULL,
    usage_date  DATE    NOT NULL,
    usage_count INTEGER NOT NULL,
    CONSTRAINT uk_image_usage_user_day UNIQUE (user_id, usage_date)
);
