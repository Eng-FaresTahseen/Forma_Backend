-- Shafeq AI Agent: persistent, user-owned workout proposals.
-- This table stores proposals only; it does not modify workout_plans or related tables.
CREATE TABLE IF NOT EXISTS coach_workout_action (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    action_type VARCHAR(48) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    payload_json TEXT NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    executed_at TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT chk_coach_workout_action_type CHECK (action_type IN ('ADD_WORKOUT_TO_EXISTING_PLAN')),
    CONSTRAINT chk_coach_workout_action_status CHECK (status IN ('PENDING', 'APPLIED', 'REJECTED', 'EXPIRED'))
);
CREATE INDEX IF NOT EXISTS idx_coach_workout_action_user_status
    ON coach_workout_action (user_id, status);
CREATE INDEX IF NOT EXISTS idx_coach_workout_action_expires
    ON coach_workout_action (status, expires_at);
