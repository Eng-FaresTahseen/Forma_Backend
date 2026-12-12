package com.ft.forma.appupdate;

import com.ft.forma.dto.AppUpdateDtos.SyncReleaseRequest;
import com.ft.forma.dto.AppUpdateDtos.SyncResult;
import com.ft.forma.entity.appupdate.AppPlatform;
import com.ft.forma.entity.appupdate.AppRelease;
import com.ft.forma.repository.appupdate.AppReleaseRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Sync rules with a fake GitHub client and mocked repositories (SQL constraints are a local-checklist item). */
class AppUpdateSyncServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final String SHA = "b".repeat(64);
    private static final String URL = "https://github.com/acme/Forma-Releases/releases/download/v1.2.0/forma-android.apk";

    private final UserRepository users = mock(UserRepository.class);
    private final AppReleaseRepository repo = mock(AppReleaseRepository.class);
    private final AppUpdateConfig config = new AppUpdateConfig("acme", "Forma-Releases", "forma-android.apk");
    private final UUID admin = UUID.randomUUID();
    private final AtomicInteger githubCalls = new AtomicInteger();

    private GithubRelease release = release(99, 7, "sha256:" + SHA);

    private static GithubRelease release(long id, long assetId, String digest) {
        return new GithubRelease(id, "v1.2.0", "Forma 1.2", "Notes", Instant.parse("2026-12-01T10:00:00Z"), false, false,
                List.of(new GithubRelease.Asset(assetId, "forma-android.apk", 5000, "uploaded", URL, digest)));
    }

    private AppUpdateSyncService service(AppUpdateConfig cfg, GithubReleaseClient client) {
        when(users.findRoleNameById(admin)).thenReturn(Optional.of("ADMIN"));
        when(repo.saveAndFlush(any(AppRelease.class))).thenAnswer(i -> i.getArgument(0));
        return new AppUpdateSyncService(users, repo, client, cfg, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private AppUpdateSyncService service() {
        return service(config, (o, r) -> { githubCalls.incrementAndGet(); return Optional.ofNullable(release); });
    }

    private static SyncReleaseRequest req(Integer vc, Integer min, Boolean force, String sha) {
        return new SyncReleaseRequest(vc, min, force, sha);
    }

    private static int status(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getStatusCode().value();
    }

    @Test
    void metadataValidation() {
        assertEquals(400, status(() -> AppUpdateSyncService.validate(null)));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(null, 0, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(0, 0, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(-3, 0, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(2_100_000_001, 0, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(10, null, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(10, -1, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(10, 11, null, null))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(10, 5, null, "xyz"))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(10, 5, null, "a".repeat(63)))));
        assertEquals(400, status(() -> AppUpdateSyncService.validate(req(10, 5, null, "g".repeat(64)))));
        var ok = AppUpdateSyncService.validate(req(10, 10, null, " " + "A".repeat(64) + " "));
        assertEquals("a".repeat(64), ok.sha256());
        assertFalse(ok.forceUpdate());
        assertTrue(AppUpdateSyncService.validate(req(10, 0, true, null)).forceUpdate());
    }

    @Test
    void nonAdminIsForbiddenAndNothingHappens() {
        var s = service();
        UUID user = UUID.randomUUID();
        when(users.findRoleNameById(user)).thenReturn(Optional.of("USER"));
        assertEquals(403, status(() -> s.sync(user, req(10, 0, null, null))));
        assertEquals(0, githubCalls.get());
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void missingOrMalformedConfigIs503WithoutCallingGithub() {
        for (AppUpdateConfig c : List.of(new AppUpdateConfig("", "", ""),
                new AppUpdateConfig("acme", "Forma-Releases", "forma-android.zip"),
                new AppUpdateConfig("a/b", "r", "x.apk"), new AppUpdateConfig("acme", "..", "x.apk"))) {
            var s = service(c, (o, r) -> { githubCalls.incrementAndGet(); return Optional.empty(); });
            assertEquals(503, status(() -> s.sync(admin, req(10, 0, null, SHA))));
        }
        assertEquals(0, githubCalls.get());
    }

    @Test
    void githubProblems() {
        var none = service(config, (o, r) -> Optional.empty());
        assertEquals(404, status(() -> none.sync(admin, req(10, 0, null, SHA))));
        var down = service(config, (o, r) -> { throw new GithubUnavailableException("boom internal detail"); });
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> down.sync(admin, req(10, 0, null, SHA)));
        assertEquals(502, e.getStatusCode().value());
        assertFalse(e.getReason().contains("boom"));
    }

    @Test
    void draftPrereleaseOrUnpublishedIsRejected() {
        for (GithubRelease r : List.of(
                new GithubRelease(1, "v", "n", "", Instant.now(), true, false, List.of()),
                new GithubRelease(1, "v", "n", "", Instant.now(), false, true, List.of()),
                new GithubRelease(1, "v", "n", "", null, false, false, List.of()))) {
            var s = service(config, (o, c) -> Optional.of(r));
            assertEquals(409, status(() -> s.sync(admin, req(10, 0, null, SHA))));
        }
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void missingOrBrokenAssetIsRejected() {
        release = new GithubRelease(99, "v1.2.0", "n", "", Instant.now(), false, false,
                List.of(new GithubRelease.Asset(1, "Forma-Android.apk", 10, "uploaded", URL, null)));
        assertEquals(422, status(() -> service().sync(admin, req(10, 0, null, SHA))));
        release = new GithubRelease(99, "v1.2.0", "n", "", Instant.now(), false, false,
                List.of(new GithubRelease.Asset(1, "forma-android.apk", 0, "uploaded", URL, null)));
        assertEquals(422, status(() -> service().sync(admin, req(10, 0, null, SHA))));
        release = new GithubRelease(99, "v1.2.0", "n", "", Instant.now(), false, false,
                List.of(new GithubRelease.Asset(1, "forma-android.apk", 10, "starter", URL, null)));
        assertEquals(422, status(() -> service().sync(admin, req(10, 0, null, SHA))));
    }

    @Test
    void foreignDownloadUrlIsNeverStored() {
        release = new GithubRelease(99, "v1.2.0", "n", "", Instant.now(), false, false,
                List.of(new GithubRelease.Asset(7, "forma-android.apk", 10, "uploaded", "https://evil.example/x.apk", null)));
        assertEquals(502, status(() -> service().sync(admin, req(10, 0, null, SHA))));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void checksumRules() {
        assertArrayEquals(new String[]{SHA, "GITHUB_DIGEST"}, AppUpdateSyncService.resolveSha256("sha256:" + SHA.toUpperCase(), null));
        assertArrayEquals(new String[]{SHA, "GITHUB_DIGEST"}, AppUpdateSyncService.resolveSha256("sha256:" + SHA, SHA));
        assertEquals(400, status(() -> AppUpdateSyncService.resolveSha256("sha256:" + SHA, "c".repeat(64))));
        assertArrayEquals(new String[]{SHA, "ADMIN_SUPPLIED"}, AppUpdateSyncService.resolveSha256(null, SHA));
        assertArrayEquals(new String[]{SHA, "ADMIN_SUPPLIED"}, AppUpdateSyncService.resolveSha256("sha512:abcd", SHA));
        assertEquals(400, status(() -> AppUpdateSyncService.resolveSha256(null, null)));
        assertEquals(400, status(() -> AppUpdateSyncService.resolveSha256("sha256:nothex", null)));
    }

    @Test
    void firstSyncCreatesRowFromGithubDataOnly() {
        var s = service();
        SyncResult r = s.sync(admin, req(12, 8, true, null));
        assertTrue(r.created());
        assertEquals(12, r.release().versionCode());
        assertEquals("v1.2.0", r.release().versionName());
        assertEquals(SHA, r.release().sha256());
        assertEquals("GITHUB_DIGEST", r.release().sha256Source());
        assertEquals(URL, r.release().githubDownloadUrl());
        assertEquals(5000, r.release().fileSizeBytes());
        assertEquals(8, r.release().minimumSupportedVersionCode());
        assertTrue(r.release().forceUpdate());
        verify(repo).saveAndFlush(any(AppRelease.class));
    }

    private AppRelease existing(int vc, long releaseId, long assetId) {
        AppRelease row = new AppRelease(AppPlatform.ANDROID, vc, NOW.minusSeconds(3600));
        row.apply("v1.2.0", "n", "", NOW, "forma-android.apk", 1, URL, SHA, "GITHUB_DIGEST", 0, false, releaseId, assetId, admin, NOW.minusSeconds(3600));
        return row;
    }

    @Test
    void repeatedSyncOfSameReleaseUpdatesInsteadOfDuplicating() {
        var s = service();
        AppRelease row = existing(12, 99, 7);
        when(repo.findByPlatformAndVersionCode(AppPlatform.ANDROID, 12)).thenReturn(Optional.of(row));
        when(repo.findByGithubAssetId(7)).thenReturn(Optional.of(row));
        when(repo.findFirstByPlatformOrderByVersionCodeDesc(AppPlatform.ANDROID)).thenReturn(Optional.of(row));
        SyncResult r = s.sync(admin, req(12, 5, true, null));
        assertFalse(r.created());
        assertEquals(5, row.getMinimumSupportedVersionCode());
        assertTrue(row.isForceUpdate());
        assertEquals(NOW, row.getUpdatedAt());
        verify(repo, times(1)).saveAndFlush(row);
    }

    @Test
    void versionCodeOfAnotherReleaseIsAConflict() {
        var s = service();
        when(repo.findByPlatformAndVersionCode(AppPlatform.ANDROID, 12)).thenReturn(Optional.of(existing(12, 1, 2)));
        assertEquals(409, status(() -> s.sync(admin, req(12, 0, null, null))));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void sameAssetUnderAnotherVersionCodeIsAConflict() {
        var s = service();
        when(repo.findByGithubAssetId(7)).thenReturn(Optional.of(existing(11, 99, 7)));
        assertEquals(409, status(() -> s.sync(admin, req(12, 0, null, null))));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void lowerVersionCodeThanLatestIsAConflict() {
        var s = service();
        when(repo.findFirstByPlatformOrderByVersionCodeDesc(AppPlatform.ANDROID)).thenReturn(Optional.of(existing(20, 1, 2)));
        assertEquals(409, status(() -> s.sync(admin, req(12, 0, null, null))));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void lostRaceOnUniqueConstraintIsAConflict() {
        var s = service();
        when(repo.saveAndFlush(any(AppRelease.class))).thenThrow(new DataIntegrityViolationException("uk"));
        assertEquals(409, status(() -> s.sync(admin, req(12, 0, null, null))));
    }
}
