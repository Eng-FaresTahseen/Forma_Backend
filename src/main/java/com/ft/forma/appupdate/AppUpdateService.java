package com.ft.forma.appupdate;

import com.ft.forma.dto.AppUpdateDtos.UpdateCheckResponse;
import com.ft.forma.entity.appupdate.AppPlatform;
import com.ft.forma.entity.appupdate.AppRelease;
import com.ft.forma.repository.appupdate.AppReleaseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Optional;

import static com.ft.forma.dto.AppUpdateDtos.MAX_VERSION_CODE;

/** Update check and download redirect for signed-in users (Milestone 2C-5). Read-only; never calls GitHub. */
@Service
public class AppUpdateService {

    private static final Logger log = LoggerFactory.getLogger(AppUpdateService.class);

    static final String DOWNLOAD_PATH = "/api/app-updates/download";

    private final AppReleaseRepository releases;
    private final AppUpdateConfig config;

    @Autowired
    public AppUpdateService(AppReleaseRepository releases, AppUpdateConfig config) {
        this.releases = releases;
        this.config = config;
    }

    @Transactional(readOnly = true)
    public UpdateCheckResponse check(String platformParam, Integer currentVersionCode) {
        AppPlatform platform = parsePlatform(platformParam);
        int current = requireVersion(currentVersionCode);
        Optional<AppRelease> latest = releases.findFirstByPlatformOrderByVersionCodeDesc(platform);
        if (latest.isEmpty()) {
            return new UpdateCheckResponse(false, false, platform.name(), null, null, null, null, null, null, null, null);
        }
        AppRelease r = latest.get();
        UpdatePolicy.Decision d = UpdatePolicy.evaluate(current, r.getVersionCode(),
                r.getMinimumSupportedVersionCode(), r.isForceUpdate());
        String url = d.updateAvailable() ? downloadPath(platform, current) : null;
        return new UpdateCheckResponse(d.updateAvailable(), d.forceUpdate(), platform.name(), r.getVersionName(),
                r.getVersionCode(), r.getMinimumSupportedVersionCode(), r.getReleaseNotes(), url,
                r.getAssetSizeBytes(), r.getSha256(), r.getPublishedAt());
    }

    /** The validated GitHub URL to redirect to. 404 when the client is already up to date or nothing is synced. */
    @Transactional(readOnly = true)
    public String resolveDownload(String platformParam, Integer currentVersionCode) {
        AppPlatform platform = parsePlatform(platformParam);
        int current = requireVersion(currentVersionCode);
        AppRelease r = releases.findFirstByPlatformOrderByVersionCodeDesc(platform)
                .filter(x -> UpdatePolicy.evaluate(current, x.getVersionCode(),
                        x.getMinimumSupportedVersionCode(), x.isForceUpdate()).updateAvailable())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No update is available."));
        if (!config.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Updates are temporarily unavailable.");
        }
        if (!DownloadUrlPolicy.isAllowed(r.getDownloadUrl(), config.owner(), config.repo(), config.assetName())) {
            log.error("Stored download URL of app_release {} failed validation; refusing to redirect", r.getId());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The update download is unavailable. Please try again later.");
        }
        return r.getDownloadUrl();
    }

    // ---------------------------------- input rules ----------------------------------

    static AppPlatform parsePlatform(String raw) {
        if (raw == null || raw.isBlank()) throw bad("platform is required (ANDROID).");
        String p = raw.trim().toUpperCase(Locale.ROOT);
        if (p.equals("IOS")) {
            throw bad("iOS updates are distributed through the App Store / TestFlight, not through this API.");
        }
        if (p.equals("ANDROID")) return AppPlatform.ANDROID;
        throw bad("platform must be ANDROID.");
    }

    static int requireVersion(Integer v) {
        if (v == null) throw bad("currentVersionCode is required.");
        if (v < 0 || v > MAX_VERSION_CODE) throw bad("currentVersionCode must be between 0 and " + MAX_VERSION_CODE + ".");
        return v;
    }

    static String downloadPath(AppPlatform platform, int current) {
        return DOWNLOAD_PATH + "?platform=" + platform.name() + "&currentVersionCode=" + current;
    }

    private static ResponseStatusException bad(String m) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, m); }
}
