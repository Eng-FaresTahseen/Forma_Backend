-- Milestone 2C-3: manual Forma Pro requests + subscription audit trail. Idempotent; mirrors
-- entity/subscription/SubscriptionRequest and SubscriptionAudit. Hibernate ddl-auto=update can create the TABLES,
-- but only this script creates the partial unique index, the CHECK constraints and the foreign key
-- (the DB-level "one PENDING request per user" guarantee). Run it before or after the first deploy.

CREATE TABLE IF NOT EXISTS subscription_request (
    id              uuid PRIMARY KEY,
    user_id         uuid        NOT NULL,
    requested_plan  varchar(16) NOT NULL DEFAULT 'PREMIUM',
    message         varchar(500),
    status          varchar(16) NOT NULL DEFAULT 'PENDING',
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    reviewed_by     uuid,
    reviewed_at     timestamptz,
    decision_note   varchar(500),
    granted_until   timestamptz
);

CREATE TABLE IF NOT EXISTS subscription_audit (
    id                  uuid PRIMARY KEY,
    user_id             uuid        NOT NULL,
    actor_id            uuid        NOT NULL,
    action              varchar(24) NOT NULL,
    previous_plan       varchar(16) NOT NULL,
    previous_expires_at timestamptz,
    new_plan            varchar(16) NOT NULL,
    new_expires_at      timestamptz,
    request_id          uuid,
    note                varchar(500),
    created_at          timestamptz NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subreq_status') THEN
        ALTER TABLE subscription_request ADD CONSTRAINT ck_subreq_status
            CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subreq_plan') THEN
        ALTER TABLE subscription_request ADD CONSTRAINT ck_subreq_plan CHECK (requested_plan = 'PREMIUM');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_subreq_user') THEN
        ALTER TABLE subscription_request ADD CONSTRAINT fk_subreq_user
            FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_subaudit_action') THEN
        ALTER TABLE subscription_audit ADD CONSTRAINT ck_subaudit_action
            CHECK (action IN ('REQUEST_APPROVED','ACTIVATE','EXTEND','DEACTIVATE'));
    END IF;
END $$;

-- At most ONE pending request per user (race-proof, also across several backend instances).
CREATE UNIQUE INDEX IF NOT EXISTS uk_subreq_one_pending ON subscription_request (user_id) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_subreq_user_created   ON subscription_request (user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_subreq_status_created ON subscription_request (status, created_at);
CREATE INDEX IF NOT EXISTS idx_subaudit_user_created ON subscription_audit (user_id, created_at);

-- Justified by the admin queries (registration charts, user list sorted/filtered by sign-up date).
CREATE INDEX IF NOT EXISTS idx_users_created_at ON users (created_at);
-- Per-user usage summaries scan image_usage/coach_usage by (user_id, usage_date): already covered by the existing
-- unique constraints uk_*_user_day. ai_usage_event is covered by idx_ai_usage_created / idx_ai_usage_user_created.
