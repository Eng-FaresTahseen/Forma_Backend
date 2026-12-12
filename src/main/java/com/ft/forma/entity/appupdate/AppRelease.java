package com.ft.forma.entity.appupdate;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One synced GitHub release asset (Milestone 2C-5). Rows are written only by the ADMIN sync; the stored
 * {@code downloadUrl} is the validated GitHub browser_download_url and is never returned to ordinary users.
 * Uniqueness (platform + versionCode, GitHub asset id), CHECKs and the FK exist only through
 * db/migrations/009_app_releases.sql.
 */
@Entity
@Table(name = "app_release")
public class AppRelease {

    public static final String SHA_GITHUB_DIGEST = "GITHUB_DIGEST";
    public static final String SHA_ADMIN_SUPPLIED = "ADMIN_SUPPLIED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, length = 16)
    private AppPlatform platform;

    @Column(name = "version_code", nullable = false)
    private int versionCode;

    @Column(name = "version_name", nullable = false, length = 128)
    private String versionName;

    @Column(name = "release_name", nullable = false, length = 255)
    private String releaseName;

    @Column(name = "release_notes", nullable = false, length = 10000)
    private String releaseNotes;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;

    @Column(name = "asset_name", nullable = false, length = 255)
    private String assetName;

    @Column(name = "asset_size_bytes", nullable = false)
    private long assetSizeBytes;

    @Column(name = "download_url", nullable = false, length = 1024)
    private String downloadUrl;

    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    @Column(name = "sha256_source", nullable = false, length = 16)
    private String sha256Source;

    @Column(name = "minimum_supported_version_code", nullable = false)
    private int minimumSupportedVersionCode;

    @Column(name = "force_update", nullable = false)
    private boolean forceUpdate;

    @Column(name = "github_release_id", nullable = false)
    private long githubReleaseId;

    @Column(name = "github_asset_id", nullable = false)
    private long githubAssetId;

    @Column(name = "synced_by")
    private UUID syncedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AppRelease() {}

    public AppRelease(AppPlatform platform, int versionCode, Instant now) {
        this.platform = platform;
        this.versionCode = versionCode;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Sets (or refreshes) everything that comes from GitHub or the admin request. */
    public void apply(String versionName, String releaseName, String releaseNotes, Instant publishedAt,
                      String assetName, long assetSizeBytes, String downloadUrl, String sha256, String sha256Source,
                      int minimumSupportedVersionCode, boolean forceUpdate,
                      long githubReleaseId, long githubAssetId, UUID adminId, Instant now) {
        this.versionName = versionName;
        this.releaseName = releaseName;
        this.releaseNotes = releaseNotes;
        this.publishedAt = publishedAt;
        this.assetName = assetName;
        this.assetSizeBytes = assetSizeBytes;
        this.downloadUrl = downloadUrl;
        this.sha256 = sha256;
        this.sha256Source = sha256Source;
        this.minimumSupportedVersionCode = minimumSupportedVersionCode;
        this.forceUpdate = forceUpdate;
        this.githubReleaseId = githubReleaseId;
        this.githubAssetId = githubAssetId;
        this.syncedBy = adminId;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public AppPlatform getPlatform() { return platform; }
    public int getVersionCode() { return versionCode; }
    public String getVersionName() { return versionName; }
    public String getReleaseName() { return releaseName; }
    public String getReleaseNotes() { return releaseNotes; }
    public Instant getPublishedAt() { return publishedAt; }
    public String getAssetName() { return assetName; }
    public long getAssetSizeBytes() { return assetSizeBytes; }
    public String getDownloadUrl() { return downloadUrl; }
    public String getSha256() { return sha256; }
    public String getSha256Source() { return sha256Source; }
    public int getMinimumSupportedVersionCode() { return minimumSupportedVersionCode; }
    public boolean isForceUpdate() { return forceUpdate; }
    public long getGithubReleaseId() { return githubReleaseId; }
    public long getGithubAssetId() { return githubAssetId; }
    public UUID getSyncedBy() { return syncedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
