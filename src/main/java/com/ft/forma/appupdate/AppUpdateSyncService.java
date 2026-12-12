package com.ft.forma.appupdate;

import com.ft.forma.dto.AppUpdateDtos.AdminReleaseView;
import com.ft.forma.dto.AppUpdateDtos.SyncReleaseRequest;
import com.ft.forma.dto.AppUpdateDtos.SyncResult;
import com.ft.forma.entity.appupdate.AppPlatform;
import com.ft.forma.entity.appupdate.AppRelease;
import com.ft.forma.repository.appupdate.AppReleaseRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.ft.forma.dto.AppUpdateDtos.MAX_VERSION_CODE;

/**
 * Manual ADMIN sync of the latest published GitHub release (Milestone 2C-5).
 *
 * Deliberately NOT one big transaction: the GitHub call must not hold a database connection. Duplicate protection is
 * the unique constraints of migration 009; a lost race surfaces as 409.
 *
 * Repeat rule: syncing the SAME release (same GitHub release id and asset id, same versionCode) again refreshes the
 * stored row (200, created=false). A versionCode or asset that belongs to a DIFFERENT release, or a versionCode lower
 * than the latest stored one, is a 409; nothing is written.
 */
@Service
public class AppUpdateSyncService {

    private static final Logger log = LoggerFactory.getLogger(AppUpdateSyncService.class);

    static final int NOTES_MAX = 10_000;
    static final int TAG_MAX = 128;
    static final int NAME_MAX = 255;
    static final long ASSET_MAX_BYTES = 1L << 30; // 1 GiB
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    private final UserRepository users;
    private final AppReleaseRepository releases;
    private final GithubReleaseClient github;
    private final AppUpdateConfig config;
    private final Clock clock;

    @Autowired
    public AppUpdateSyncService(UserRepository users, AppReleaseRepository releases,
                                GithubReleaseClient github, AppUpdateConfig config) {
        this(users, releases, github, config, Clock.systemUTC());
    }

    AppUpdateSyncService(UserRepository users, AppReleaseRepository releases,
                         GithubReleaseClient github, AppUpdateConfig config, Clock clock) {
        this.users = users;
        this.releases = releases;
        this.github = github;
        this.config = config;
        this.clock = clock;
    }

    public SyncResult sync(UUID adminId, SyncReleaseRequest body) {
        requireAdmin(adminId);
        Validated v = validate(body);
        if (!config.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "App update sync is not configured on the server.");
        }

        GithubRelease release = fetch();
        if (release.draft() || release.prerelease() || release.publishedAt() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The latest GitHub release is not a published, final release.");
        }
        String tag = release.tagName().trim();
        if (tag.isEmpty() || tag.length() > TAG_MAX || hasControlChars(tag)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The release tag is not usable.");
        }

        GithubRelease.Asset asset = release.assets().stream()
                .filter(a -> config.assetName().equals(a.name())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "The latest release has no asset named '" + config.assetName() + "'."));
        if (asset.state() != null && !"uploaded".equals(asset.state())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The release asset is not fully uploaded.");
        }
        if (asset.size() <= 0 || asset.size() > ASSET_MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The release asset has an unusable size.");
        }
        if (!DownloadUrlPolicy.isAllowed(asset.browserDownloadUrl(), config.owner(), config.repo(), config.assetName())) {
            log.warn("GitHub returned a download URL outside the allowed pattern for release {}", release.id());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned an unexpected download URL.");
        }

        String[] sha = resolveSha256(asset.digest(), v.sha256());

        String releaseName = clip(release.name() == null || release.name().isBlank() ? tag : release.name().trim(), NAME_MAX);
        String notes = clip(release.body() == null ? "" : release.body().strip(), NOTES_MAX);
        var now = clock.instant();

        AppRelease sameCode = releases.findByPlatformAndVersionCode(AppPlatform.ANDROID, v.versionCode()).orElse(null);
        boolean created = sameCode == null;
        if (sameCode != null && (sameCode.getGithubReleaseId() != release.id() || sameCode.getGithubAssetId() != asset.id())) {
            throw conflict("versionCode " + v.versionCode() + " already belongs to release '"
                    + sameCode.getVersionName() + "'. Each release needs its own, higher versionCode.");
        }
        Optional<AppRelease> sameAsset = releases.findByGithubAssetId(asset.id());
        if (sameAsset.isPresent() && sameAsset.get().getVersionCode() != v.versionCode()) {
            throw conflict("This GitHub asset was already synced as versionCode " + sameAsset.get().getVersionCode() + ".");
        }
        Optional<AppRelease> latest = releases.findFirstByPlatformOrderByVersionCodeDesc(AppPlatform.ANDROID);
        if (latest.isPresent() && v.versionCode() < latest.get().getVersionCode()) {
            throw conflict("versionCode " + v.versionCode() + " is lower than the latest synced versionCode "
                    + latest.get().getVersionCode() + ".");
        }

        AppRelease row = sameCode != null ? sameCode : new AppRelease(AppPlatform.ANDROID, v.versionCode(), now);
        row.apply(tag, releaseName, notes, release.publishedAt(), asset.name(), asset.size(), asset.browserDownloadUrl(),
                sha[0], sha[1], v.minimumSupportedVersionCode(), v.forceUpdate(), release.id(), asset.id(), adminId, now);
        try {
            row = releases.saveAndFlush(row);
        } catch (DataIntegrityViolationException e) {
            throw conflict("This release was just synced by someone else. Please retry.");
        }
        return new SyncResult(created, AdminReleaseView.from(row));
    }

    // ---------------------------------- internals ----------------------------------

    record Validated(int versionCode, int minimumSupportedVersionCode, boolean forceUpdate, String sha256) {}

    /** Request rules: versionCode 1..2100000000, 0 <= minimumSupportedVersionCode <= versionCode, sha256 64 hex or absent. */
    static Validated validate(SyncReleaseRequest b) {
        if (b == null) throw bad("The request body is required.");
        Integer vc = b.versionCode();
        Integer min = b.minimumSupportedVersionCode();
        if (vc == null || vc < 1 || vc > MAX_VERSION_CODE) throw bad("versionCode must be between 1 and " + MAX_VERSION_CODE + ".");
        if (min == null || min < 0 || min > vc) throw bad("minimumSupportedVersionCode must be between 0 and versionCode.");
        String sha = null;
        if (b.sha256() != null && !b.sha256().isBlank()) {
            String s = b.sha256().trim();
            if (!SHA256.matcher(s).matches()) throw bad("sha256 must be 64 hexadecimal characters.");
            sha = s.toLowerCase(Locale.ROOT);
        }
        return new Validated(vc, min, Boolean.TRUE.equals(b.forceUpdate()), sha);
    }

    /** Returns {hex, source}. GitHub's digest wins; a supplied value must agree with it; with neither it is a 400. */
    static String[] resolveSha256(String githubDigest, String supplied) {
        String fromGithub = null;
        if (githubDigest != null && githubDigest.regionMatches(true, 0, "sha256:", 0, 7)) {
            String hex = githubDigest.substring(7).trim();
            if (SHA256.matcher(hex).matches()) fromGithub = hex.toLowerCase(Locale.ROOT);
        }
        if (fromGithub != null) {
            if (supplied != null && !supplied.equals(fromGithub)) {
                throw bad("sha256 does not match the digest GitHub reports for the asset.");
            }
            return new String[]{fromGithub, AppRelease.SHA_GITHUB_DIGEST};
        }
        if (supplied == null) throw bad("sha256 is required: GitHub did not report a digest for this asset.");
        return new String[]{supplied, AppRelease.SHA_ADMIN_SUPPLIED};
    }

    private GithubRelease fetch() {
        try {
            return github.fetchLatest(config.owner(), config.repo()).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "No published release was found in the configured repository."));
        } catch (GithubUnavailableException e) {
            log.warn("GitHub release lookup failed: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "GitHub is unavailable or returned an unexpected answer. Please try again later.");
        }
    }

    private void requireAdmin(UUID adminId) {
        if (!"ADMIN".equals(users.findRoleNameById(adminId).orElse(null))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to do that.");
        }
    }

    private static boolean hasControlChars(String s) {
        return s.chars().anyMatch(c -> c < 0x20 || c == 0x7f);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static ResponseStatusException bad(String m) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, m); }

    private static ResponseStatusException conflict(String m) { return new ResponseStatusException(HttpStatus.CONFLICT, m); }
}
