-- Milestone 2C-4A: support tickets, public messages, internal admin notes, support event history.
-- Idempotent; mirrors entity/support/*. Hibernate ddl-auto=update can create the bare TABLES, but only this script
-- adds the foreign keys, CHECK constraints and ALL indexes (including the partial and DESC ones). Run it on every
-- environment, before or after the first deploy. Migrations 001-006 are untouched.

CREATE TABLE IF NOT EXISTS support_ticket (
    id                    uuid PRIMARY KEY,
    user_id               uuid         NOT NULL,
    subject               varchar(120) NOT NULL,
    category              varchar(24)  NOT NULL,
    status                varchar(16)  NOT NULL DEFAULT 'OPEN',
    assigned_admin_id     uuid,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,
    last_activity_at      timestamptz  NOT NULL,
    closed_at             timestamptz,
    last_user_message_at  timestamptz,
    last_admin_message_at timestamptz,
    user_last_read_at     timestamptz,
    admin_last_read_at    timestamptz
);

CREATE TABLE IF NOT EXISTS support_message (
    id              uuid PRIMARY KEY,
    ticket_id       uuid          NOT NULL,
    author_user_id  uuid          NOT NULL,   -- no FK on purpose: history survives deleting an admin account
    author_side     varchar(8)    NOT NULL,
    body            varchar(4000) NOT NULL,
    created_at      timestamptz   NOT NULL
);

CREATE TABLE IF NOT EXISTS support_internal_note (
    id               uuid PRIMARY KEY,
    ticket_id        uuid          NOT NULL,
    author_admin_id  uuid          NOT NULL,  -- no FK on purpose (same reason)
    body             varchar(2000) NOT NULL,
    created_at       timestamptz   NOT NULL
);

CREATE TABLE IF NOT EXISTS support_event (
    id          uuid PRIMARY KEY,
    ticket_id   uuid        NOT NULL,
    actor_id    uuid        NOT NULL,
    event_type  varchar(20) NOT NULL,
    from_value  varchar(40),
    to_value    varchar(40),
    created_at  timestamptz NOT NULL
);

DO $$
BEGIN
    -- foreign keys
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_support_ticket_user') THEN
        ALTER TABLE support_ticket ADD CONSTRAINT fk_support_ticket_user
            FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_support_ticket_assignee') THEN
        ALTER TABLE support_ticket ADD CONSTRAINT fk_support_ticket_assignee
            FOREIGN KEY (assigned_admin_id) REFERENCES users (id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_support_message_ticket') THEN
        ALTER TABLE support_message ADD CONSTRAINT fk_support_message_ticket
            FOREIGN KEY (ticket_id) REFERENCES support_ticket (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_support_note_ticket') THEN
        ALTER TABLE support_internal_note ADD CONSTRAINT fk_support_note_ticket
            FOREIGN KEY (ticket_id) REFERENCES support_ticket (id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_support_event_ticket') THEN
        ALTER TABLE support_event ADD CONSTRAINT fk_support_event_ticket
            FOREIGN KEY (ticket_id) REFERENCES support_ticket (id) ON DELETE CASCADE;
    END IF;

    -- value checks
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_ticket_status') THEN
        ALTER TABLE support_ticket ADD CONSTRAINT ck_support_ticket_status
            CHECK (status IN ('OPEN','IN_PROGRESS','RESOLVED','CLOSED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_ticket_category') THEN
        ALTER TABLE support_ticket ADD CONSTRAINT ck_support_ticket_category
            CHECK (category IN ('ACCOUNT','SUBSCRIPTION','WORKOUT','NUTRITION','AI_COACH','BUG_REPORT','OTHER'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_ticket_subject') THEN
        ALTER TABLE support_ticket ADD CONSTRAINT ck_support_ticket_subject
            CHECK (char_length(btrim(subject)) BETWEEN 1 AND 120);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_ticket_closed_at') THEN
        ALTER TABLE support_ticket ADD CONSTRAINT ck_support_ticket_closed_at
            CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_message_side') THEN
        ALTER TABLE support_message ADD CONSTRAINT ck_support_message_side CHECK (author_side IN ('USER','ADMIN'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_message_body') THEN
        ALTER TABLE support_message ADD CONSTRAINT ck_support_message_body
            CHECK (char_length(btrim(body)) BETWEEN 1 AND 4000);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_note_body') THEN
        ALTER TABLE support_internal_note ADD CONSTRAINT ck_support_note_body
            CHECK (char_length(btrim(body)) BETWEEN 1 AND 2000);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_support_event_type') THEN
        ALTER TABLE support_event ADD CONSTRAINT ck_support_event_type
            CHECK (event_type IN ('CREATED','STATUS_CHANGED','ASSIGNED','UNASSIGNED'));
    END IF;
END $$;

-- Ticket lists: a user's own tickets, the admin inbox, and the admin status / assignee / date filters.
CREATE INDEX IF NOT EXISTS idx_support_ticket_user_activity   ON support_ticket (user_id, last_activity_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_support_ticket_activity        ON support_ticket (last_activity_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_support_ticket_status_activity ON support_ticket (status, last_activity_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_support_ticket_created         ON support_ticket (created_at);
CREATE INDEX IF NOT EXISTS idx_support_ticket_assignee        ON support_ticket (assigned_admin_id) WHERE assigned_admin_id IS NOT NULL;
-- The per-user open-ticket cap counts active (not CLOSED) tickets of one user.
CREATE INDEX IF NOT EXISTS idx_support_ticket_user_active     ON support_ticket (user_id) WHERE status <> 'CLOSED';

-- Message pagination (stable order created_at, id) and the user's unread-message count (ticket + side + time).
CREATE INDEX IF NOT EXISTS idx_support_message_ticket_created ON support_message (ticket_id, created_at, id);
CREATE INDEX IF NOT EXISTS idx_support_message_ticket_side    ON support_message (ticket_id, author_side, created_at);
CREATE INDEX IF NOT EXISTS idx_support_note_ticket_created    ON support_internal_note (ticket_id, created_at, id);
CREATE INDEX IF NOT EXISTS idx_support_event_ticket_created   ON support_event (ticket_id, created_at DESC, id DESC);
