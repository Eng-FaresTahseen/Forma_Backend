-- Milestone 3B-1: per-attempt actual token metadata on ai_usage_event.
-- Hibernate (ddl-auto=update) adds these columns/constraint automatically; use this file only to
-- apply them by hand. Safe to run twice. All new columns are nullable: NULL usage_accuracy = a row
-- written before 3B-1 (its input/output_tokens are legacy and are NOT counted as actual usage).
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS operation_id        UUID;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS attempt_seq         INTEGER;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS attempt_status      VARCHAR(16);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS usage_accuracy      VARCHAR(12);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS total_tokens        INTEGER;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS cached_input_tokens INTEGER;
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS resolved_model      VARCHAR(120);
ALTER TABLE ai_usage_event ADD COLUMN IF NOT EXISTS provider_request_id VARCHAR(100);

-- One stored row per (operation, attempt). NULLs (legacy rows) never conflict.
CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_usage_op_attempt ON ai_usage_event (operation_id, attempt_seq);
