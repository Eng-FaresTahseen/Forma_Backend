package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ft.forma.entity.appupdate.AppRelease;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/**
 * App update API shapes (Milestone 2C-5). Request bodies carry no user id, role, platform or URL; unknown JSON
 * properties are ignored. The user-facing response never contains the raw GitHub URL or any admin metadata.
 */
public final class AppUpdateDtos {
    private AppUpdateDtos() {}

    /** Android's own upper limit for versionCode. */
    public static final int MAX_VERSION_CODE = 2_100_000_000;

    // ------------------------------ request (ADMIN only) ------------------------------

    /**
     * Facts that cannot be read reliably from a GitHub release. {@code sha256} is needed only when GitHub does not
     * publish a digest for the asset (and must equal that digest when it does). {@code forceUpdate} defaults to false.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SyncReleaseRequest(
            @NotNull(message = "versionCode is required.")
            @Min(value = 1, message = "versionCode must be between 1 and 2100000000.")
            @Max(value = MAX_VERSION_CODE, message = "versionCode must be between 1 and 2100000000.") Integer versionCode,
            @NotNull(message = "minimumSupportedVersionCode is required.")
            @Min(value = 0, message = "minimumSupportedVersionCode must be between 0 and versionCode.")
            @Max(value = MAX_VERSION_CODE, message = "minimumSupportedVersionCode must be between 0 and versionCode.") Integer minimumSupportedVersionCode,
            Boolean forceUpdate,
            @Size(max = 71, message = "sha256 must be 64 hexadecimal characters.") String sha256
    ) {}

    // ------------------------------ responses ------------------------------

    /** ADMIN view of a synced release. */
    public record AdminReleaseView(
            UUID id, String platform, int versionCode, String versionName, String releaseName,
            Instant publishedAt, String assetName, long fileSizeBytes, String sha256, String sha256Source,
            int minimumSupportedVersionCode, boolean forceUpdate,
            long githubReleaseId, long githubAssetId, String githubDownloadUrl,
            Instant createdAt, Instant updatedAt
    ) {
        public static AdminReleaseView from(AppRelease r) {
            return new AdminReleaseView(r.getId(), r.getPlatform().name(), r.getVersionCode(), r.getVersionName(),
                    r.getReleaseName(), r.getPublishedAt(), r.getAssetName(), r.getAssetSizeBytes(), r.getSha256(),
                    r.getSha256Source(), r.getMinimumSupportedVersionCode(), r.isForceUpdate(),
                    r.getGithubReleaseId(), r.getGithubAssetId(), r.getDownloadUrl(), r.getCreatedAt(), r.getUpdatedAt());
        }
    }

    /** {@code created} is true for a new row, false when an existing row of the same release was refreshed. */
    public record SyncResult(boolean created, AdminReleaseView release) {}

    /**
     * What the app receives. With no synced release every field except {@code updateAvailable} (false),
     * {@code forceUpdate} (false) and {@code platform} is null. {@code downloadUrl} (a path on this API, never the
     * GitHub URL) is non-null only when {@code updateAvailable} is true.
     */
    public record UpdateCheckResponse(
            boolean updateAvailable, boolean forceUpdate, String platform,
            String latestVersion, Integer latestVersionCode, Integer minimumSupportedVersionCode,
            String releaseNotes, String downloadUrl, Long fileSizeBytes, String sha256, Instant publishedAt
    ) {}
}
