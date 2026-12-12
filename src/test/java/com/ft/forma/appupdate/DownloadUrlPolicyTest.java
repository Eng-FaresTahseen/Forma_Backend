package com.ft.forma.appupdate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The redirect / storage allow-list. */
class DownloadUrlPolicyTest {

    private static final String BASE = "https://github.com/acme/Forma-Releases/releases/download/v1.2.0/forma-android.apk";

    private static boolean ok(String url) {
        return DownloadUrlPolicy.isAllowed(url, "acme", "Forma-Releases", "forma-android.apk");
    }

    @Test
    void acceptsTheExactGithubReleaseAssetUrl() {
        assertTrue(ok(BASE));
        assertTrue(ok("https://GitHub.com:443/ACME/forma-releases/releases/download/v1.2.0/forma-android.apk"));
    }

    @Test
    void rejectsOtherSchemesHostsAndPorts() {
        assertFalse(ok(BASE.replace("https://", "http://")));
        assertFalse(ok("https://evil.example/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://github.com.evil.example/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://objects.githubusercontent.com/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://github.com:8443/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://user:pw@github.com/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://evil.example@github.com/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("//github.com/acme/Forma-Releases/releases/download/v1/forma-android.apk"));
    }

    @Test
    void rejectsOtherRepositoriesAndAssets() {
        assertFalse(ok("https://github.com/other/Forma-Releases/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://github.com/acme/other/releases/download/v1/forma-android.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/download/v1/other.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/archive/v1/forma-android.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/latest/download/forma-android.apk"));
    }

    @Test
    void rejectsTraversalQueryFragmentAndOddCharacters() {
        assertFalse(ok(BASE + "?token=1"));
        assertFalse(ok(BASE + "#x"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/download/../forma-android.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/download/%2e%2e/forma-android.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/download/v1%2Fx/forma-android.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/download/v1/extra/forma-android.apk"));
        assertFalse(ok("https://github.com/acme/Forma-Releases/releases/download//forma-android.apk"));
        assertFalse(ok(BASE + " "));
        assertFalse(ok("https://github.com/acme\\x/Forma-Releases/releases/download/v1/forma-android.apk"));
    }

    @Test
    void rejectsNullEmptyAndOverlong() {
        assertFalse(ok(null));
        assertFalse(ok(""));
        assertFalse(ok(BASE.replace("v1.2.0", "v".repeat(1100))));
    }
}
