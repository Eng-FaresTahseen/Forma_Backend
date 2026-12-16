-- Session 1: email verification. Forward-only and idempotent; mirrors entity/identity/User (email_verified) and
-- entity/identity/EmailVerification. Hibernate ddl-auto=update can also create these; this script is the explicit version.
-- Run it before or after the first deploy of the feature: both orders work.
--
-- EXISTING USERS STAY VERIFIED. The backfill only touches rows whose email_verified is NULL (rows that existed before the
-- column), so re-running this script never flips an account that signed up afterwards (those are explicitly FALSE until
-- they verify). No role, plan or subscription column is read or written here.

ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified boolean;
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified_at timestamptz;

UPDATE users SET email_verified = TRUE, email_verified_at = COALESCE(email_verified_at, created_at)
 WHERE email_verified IS NULL;

-- DEFAULT TRUE on purpose: a row written by an instance that does not know this column yet (rolling deploy) must not be
-- locked out. The new signup code sets FALSE explicitly.
ALTER TABLE users ALTER COLUMN email_verified SET DEFAULT TRUE;
ALTER TABLE users ALTER COLUMN email_verified SET NOT NULL;

-- One pending code per user. code_hash = hex HMAC-SHA256(server pepper, userId:code): the code itself is never stored.
CREATE TABLE IF NOT EXISTS email_verification (
    id                uuid PRIMARY KEY,
    user_id           uuid        NOT NULL UNIQUE REFERENCES users (id) ON DELETE CASCADE,
    code_hash         varchar(64) NOT NULL,
    expires_at        timestamptz NOT NULL,
    failed_attempts   integer     NOT NULL DEFAULT 0,
    last_sent_at      timestamptz,
    send_window_start timestamptz,
    send_count        integer     NOT NULL DEFAULT 0,
    consumed_at       timestamptz,
    created_at        timestamptz NOT NULL
);
