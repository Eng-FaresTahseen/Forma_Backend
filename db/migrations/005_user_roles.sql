-- Milestone 2C-2: application roles (USER / ADMIN) on users. Idempotent; mirrors entity/identity/User.role.
-- Hibernate ddl-auto=update can also add the column (columnDefinition default 'USER'); this script is the explicit,
-- reviewable version and also adds the CHECK constraint. Run it before or after the first deploy: both orders work.
-- Every existing user becomes USER. Nobody becomes ADMIN here: see docs/ROLES_AND_ADMIN.md for the first-admin steps.

ALTER TABLE users ADD COLUMN IF NOT EXISTS role varchar(16);

UPDATE users SET role = 'USER' WHERE role IS NULL;

ALTER TABLE users ALTER COLUMN role SET DEFAULT 'USER';
ALTER TABLE users ALTER COLUMN role SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_users_role') THEN
        ALTER TABLE users ADD CONSTRAINT ck_users_role CHECK (role IN ('USER','ADMIN'));
    END IF;
END $$;

-- Tiny partial index: "is there an administrator?" (bootstrap) and later admin listings.
CREATE INDEX IF NOT EXISTS idx_users_admin ON users (role) WHERE role = 'ADMIN';
