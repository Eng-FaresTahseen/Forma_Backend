package com.ft.forma.appupdate;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class GithubReleaseParserTest {

    static final String JSON = """
            {"id": 99, "tag_name": "v1.2.0", "name": "Forma 1.2", "body": "Fixes", "draft": false, "prerelease": false,
             "published_at": "2026-12-01T10:00:00Z",
             "assets": [
               {"id": 7, "name": "forma-android.apk", "size": 1234, "state": "uploaded",
                "browser_download_url": "https://github.com/acme/Forma-Releases/releases/download/v1.2.0/forma-android.apk",
                "digest": "sha256:%s"},
               {"id": 8, "name": "notes.txt", "size": 10, "state": "uploaded", "browser_download_url": "https://x"}]}
            """.formatted("a".repeat(64));

    @Test
    void parsesReleaseAndAssets() {
        GithubRelease r = GithubReleaseParser.parse(JSON);
        assertEquals(99, r.id());
        assertEquals("v1.2.0", r.tagName());
        assertEquals(Instant.parse("2026-12-01T10:00:00Z"), r.publishedAt());
        assertFalse(r.draft());
        assertEquals(2, r.assets().size());
        assertEquals("sha256:" + "a".repeat(64), r.assets().get(0).digest());
        assertNull(r.assets().get(1).digest());
    }

    @Test
    void unreadableAnswersAreUnavailable() {
        assertThrows(GithubUnavailableException.class, () -> GithubReleaseParser.parse("not json"));
        assertThrows(GithubUnavailableException.class, () -> GithubReleaseParser.parse("[]"));
        assertThrows(GithubUnavailableException.class, () -> GithubReleaseParser.parse("{\"id\":1}"));
        assertThrows(GithubUnavailableException.class,
                () -> GithubReleaseParser.parse("{\"id\":1,\"tag_name\":\"v\",\"published_at\":\"yesterday\"}"));
    }
}
