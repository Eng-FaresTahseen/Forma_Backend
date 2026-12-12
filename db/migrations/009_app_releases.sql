-- Milestone 2C-5: synced GitHub release metadata for Android app updates.
-- Idempotent (safe to run twice); mirrors entity/appupdate/AppRelease.
-- Hibernate ddl-auto=update can create the bare TABLE, but only this script adds the UNIQUE constraints, CHECKs and the FK.
-- Run it on every environment BEFORE the first sync. Migrations 001-008 are untouched.

CREATE TABLE IF NOT EXISTS app_release (
    id                             uuid PRIMARY KEY,
    platform                       varchar(16)   NOT NULL,
    version_code                   integer       NOT NULL,
    version_name                   varchar(128)  NOT NULL,
    release_name                   varchar(255)  NOT NULL,
    release_notes                  varchar(10000) NOT NULL,
    published_at                   timestamptz   NOT NULL,
    asset_name                     varchar(255)  NOT NULL,
    asset_size_bytes               bigint        NOT NULL,
    download_url                   varchar(1024) NOT NULL,
    sha256                         varchar(64)   NOT NULL,
    sha256_source                  varchar(16)   NOT NULL,
    minimum_supported_version_code integer       NOT NULL,
    force_update                   boolean       NOT NULL DEFAULT false,
    github_release_id              bigint        NOT NULL,
    github_asset_id                bigint        NOT NULL,
    synced_by                      uuid,
    created_at                     timestamptz   NOT NULL,
    updated_at                     timestamptz   NOT NULL
);

DO $$
BEGIN
    -- One row per platform + versionCode. Its index also serves "latest = highest version_code for a platform".
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_app_release_platform_version') THEN
        ALTER TABLE app_release ADD CONSTRAINT uk_app_release_platform_version UNIQUE (platform, version_code);
    END IF;
    -- One row per GitHub release asset.
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uk_app_release_github_asset') THEN
        ALTER TABLE app_release ADD CONSTRAINT uk_app_release_github_asset UNIQUE (github_asset_id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_app_release_platform') THEN
        ALTER TABLE app_release ADD CONSTRAINT ck_app_release_platform CHECK (platform IN ('ANDROID'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_app_release_versions') THEN
        ALTER TABLE app_release ADD CONSTRAINT ck_app_release_versions
            CHECK (version_code BETWEEN 1 AND 2100000000
                   AND minimum_supported_version_code BETWEEN 0 AND version_code);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_app_release_size') THEN
        ALTER TABLE app_release ADD CONSTRAINT ck_app_release_size CHECK (asset_size_bytes > 0);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_app_release_sha256') THEN
        ALTER TABLE app_release ADD CONSTRAINT ck_app_release_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_app_release_sha256_source') THEN
        ALTER TABLE app_release ADD CONSTRAINT ck_app_release_sha256_source
            CHECK (sha256_source IN ('GITHUB_DIGEST', 'ADMIN_SUPPLIED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_app_release_url') THEN
        ALTER TABLE app_release ADD CONSTRAINT ck_app_release_url CHECK (download_url LIKE 'https://github.com/%');
    END IF;
    -- history survives deleting an admin account
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_app_release_synced_by') THEN
        ALTER TABLE app_release ADD CONSTRAINT fk_app_release_synced_by
            FOREIGN KEY (synced_by) REFERENCES users (id) ON DELETE SET NULL;
    END IF;
END $$;
