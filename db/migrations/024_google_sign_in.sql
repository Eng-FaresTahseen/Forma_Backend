-- Google Sign-In. Forward-only and idempotent; mirrors entity/identity/User (google_sub).
-- Apply BEFORE deploying if JPA_DDL_AUTO is none or validate: the User entity maps the new column.
-- Existing rows keep google_sub NULL (any number of NULLs is allowed by the unique index).

ALTER TABLE users ADD COLUMN IF NOT EXISTS google_sub varchar(255);

-- Accounts created through Google have no password. No effect if the column is already nullable.
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;

-- Hibernate ddl-auto=update may already have made a unique constraint under its own name: do not add a second one.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_index i
          JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
         WHERE i.indrelid = 'users'::regclass
           AND i.indisunique
           AND i.indnkeyatts = 1
           AND i.indpred IS NULL
           AND a.attname = 'google_sub'
    ) THEN
        CREATE UNIQUE INDEX uk_users_google_sub ON users (google_sub);
    END IF;
END
$$;
