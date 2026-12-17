-- Forgot password. Forward-only and idempotent; mirrors entity/identity/PasswordResetChallenge.
-- Hibernate ddl-auto=update can create this table BEFORE this script runs. Hibernate creates the primary key and the
-- unique constraint on user_id, but NOT the foreign key (the entity stores user_id as a plain UUID). So the table and the
-- foreign key are handled separately below: CREATE TABLE IF NOT EXISTS skips an existing table, and the DO block then adds
-- the missing foreign key. Both orders work (script first, or Hibernate first), and re-running it changes nothing.
--
-- Only touches password_reset_challenge. users, roles, subscriptions, refresh_tokens and email_verification are not read for
-- change, altered or backfilled, so every existing row there stays exactly as it is.
--
-- One pending code per user (user_id UNIQUE): issuing a new code replaces the row's hash, which invalidates the previous
-- code. code_hash = hex HMAC-SHA256(PASSWORD_RESET_CODE_PEPPER, "password-reset:" || userId || ":" || code): the code
-- itself is never stored. This is deliberately NOT the email_verification table.

CREATE TABLE IF NOT EXISTS password_reset_challenge (
                                                        id                uuid PRIMARY KEY,
                                                        user_id           uuid        NOT NULL UNIQUE,
                                                        code_hash         varchar(64) NOT NULL,
    expires_at        timestamptz NOT NULL,
    failed_attempts   integer     NOT NULL DEFAULT 0,
    last_sent_at      timestamptz,
    send_window_start timestamptz,
    send_count        integer     NOT NULL DEFAULT 0,
    consumed_at       timestamptz,
    created_at        timestamptz NOT NULL
    );

-- Foreign key user_id -> users(id) ON DELETE CASCADE, added only if the table has no foreign key to users yet. The check is
-- by name and by shape (any foreign key from this table to users), so a table that already has one under another name
-- (for example an auto-generated one) does not get a duplicate.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conrelid = 'password_reset_challenge'::regclass
           AND contype  = 'f'
           AND (conname = 'fk_password_reset_challenge_user'
                OR confrelid = 'users'::regclass)
    ) THEN
        -- Reset codes of a user that no longer exists are worthless: drop those challenge rows (this table only) so the
        -- constraint can be created. Nothing in users or any other table is touched.
DELETE FROM password_reset_challenge c
WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.id = c.user_id);

ALTER TABLE password_reset_challenge
    ADD CONSTRAINT fk_password_reset_challenge_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE;
END IF;
END
$$;

-- Housekeeping lookups (for example "delete expired challenges"); the unique index on user_id already serves the
-- request path.
CREATE INDEX IF NOT EXISTS idx_password_reset_challenge_expires_at ON password_reset_challenge (expires_at);