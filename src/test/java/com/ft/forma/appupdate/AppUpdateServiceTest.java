package com.ft.forma.appupdate;

import com.ft.forma.dto.AppUpdateDtos.UpdateCheckResponse;
import com.ft.forma.entity.appupdate.AppPlatform;
import com.ft.forma.entity.appupdate.AppRelease;
import com.ft.forma.repository.appupdate.AppReleaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Update check and redirect resolution with a mocked repository. */
class AppUpdateServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final String URL = "https://github.com/acme/Forma-Releases/releases/download/v2/forma-android.apk";

    private final AppReleaseRepository repo = mock(AppReleaseRepository.class);
    private final AppUpdateConfig config = new AppUpdateConfig("acme", "Forma-Releases", "forma-android.apk");
    private final AppUpdateService service = new AppUpdateService(repo, config);

    private void latest(int vc, int min, boolean force, String url) {
        AppRelease r = new AppRelease(AppPlatform.ANDROID, vc, NOW);
        r.apply("v2", "Forma 2", "Notes", NOW, "forma-android.apk", 4242, url, "c".repeat(64), "GITHUB_DIGEST", min, force, 1, 2, UUID.randomUUID(), NOW);
        when(repo.findFirstByPlatformOrderByVersionCodeDesc(AppPlatform.ANDROID)).thenReturn(Optional.of(r));
    }

    private static int status(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getStatusCode().value();
    }

    @Test
    void noReleaseSyncedIsASafeNoUpdate() {
        when(repo.findFirstByPlatformOrderByVersionCodeDesc(AppPlatform.ANDROID)).thenReturn(Optional.empty());
        UpdateCheckResponse r = service.check("ANDROID", 5);
        assertFalse(r.updateAvailable());
        assertFalse(r.forceUpdate());
        assertNull(r.latestVersionCode());
        assertNull(r.downloadUrl());
        assertEquals("ANDROID", r.platform());
    }

    @Test
    void updateAvailableCarriesSpringDownloadPathNotGithubUrl() {
        latest(12, 0, false, URL);
        UpdateCheckResponse r = service.check("android", 11);
        assertTrue(r.updateAvailable());
        assertFalse(r.forceUpdate());
        assertEquals("/api/app-updates/download?platform=ANDROID&currentVersionCode=11", r.downloadUrl());
        assertFalse(r.downloadUrl().contains("github"));
        assertEquals(12, r.latestVersionCode());
        assertEquals("v2", r.latestVersion());
        assertEquals(4242L, r.fileSizeBytes());
        assertEquals("c".repeat(64), r.sha256());
        assertEquals(NOW, r.publishedAt());
        assertEquals("Notes", r.releaseNotes());
    }

    @Test
    void belowMinimumIsMandatoryAndUpToDateIsNot() {
        latest(12, 9, false, URL);
        assertTrue(service.check("ANDROID", 8).forceUpdate());
        assertFalse(service.check("ANDROID", 9).forceUpdate());
        UpdateCheckResponse same = service.check("ANDROID", 12);
        assertFalse(same.updateAvailable());
        assertFalse(same.forceUpdate());
        assertNull(same.downloadUrl());
    }

    @Test
    void inputValidation() {
        assertEquals(400, status(() -> service.check(null, 1)));
        assertEquals(400, status(() -> service.check(" ", 1)));
        assertEquals(400, status(() -> service.check("WINDOWS", 1)));
        assertEquals(400, status(() -> service.check("ANDROID", null)));
        assertEquals(400, status(() -> service.check("ANDROID", -1)));
        assertEquals(400, status(() -> service.check("ANDROID", 2_100_000_001)));
        ResponseStatusException ios = assertThrows(ResponseStatusException.class, () -> service.check("iOS", 1));
        assertEquals(400, ios.getStatusCode().value());
        assertTrue(ios.getReason().contains("App Store"));
        verifyNoInteractions(repo);
    }

    @Test
    void downloadResolvesStoredValidatedUrlOnlyWhenBehind() {
        latest(12, 0, false, URL);
        assertEquals(URL, service.resolveDownload("ANDROID", 3));
        assertEquals(404, status(() -> service.resolveDownload("ANDROID", 12)));
        assertEquals(404, status(() -> service.resolveDownload("ANDROID", 50)));
    }

    @Test
    void downloadWithoutAnyReleaseIs404() {
        when(repo.findFirstByPlatformOrderByVersionCodeDesc(AppPlatform.ANDROID)).thenReturn(Optional.empty());
        assertEquals(404, status(() -> service.resolveDownload("ANDROID", 1)));
    }

    @Test
    void downloadRefusesStoredUrlThatFailsValidation() {
        latest(12, 0, false, "https://evil.example/acme/Forma-Releases/releases/download/v2/forma-android.apk");
        assertEquals(502, status(() -> service.resolveDownload("ANDROID", 1)));
        latest(12, 0, false, "http://github.com/acme/Forma-Releases/releases/download/v2/forma-android.apk");
        assertEquals(502, status(() -> service.resolveDownload("ANDROID", 1)));
    }

    @Test
    void downloadRefusesWhenConfigurationIsMissing() {
        var s = new AppUpdateService(repo, new AppUpdateConfig("", "", ""));
        latest(12, 0, false, URL);
        assertEquals(503, status(() -> s.resolveDownload("ANDROID", 1)));
    }
}
