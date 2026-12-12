package com.ft.forma.repository.appupdate;

import com.ft.forma.entity.appupdate.AppPlatform;
import com.ft.forma.entity.appupdate.AppRelease;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AppReleaseRepository extends JpaRepository<AppRelease, UUID> {

    /** Latest = highest versionCode. Served by the unique index (platform, version_code), scanned backwards. */
    Optional<AppRelease> findFirstByPlatformOrderByVersionCodeDesc(AppPlatform platform);

    Optional<AppRelease> findByPlatformAndVersionCode(AppPlatform platform, int versionCode);

    Optional<AppRelease> findByGithubAssetId(long githubAssetId);
}
