package com.ft.forma.appupdate;

import java.time.Instant;
import java.util.List;

/** The few fields of a GitHub release this milestone reads. */
public record GithubRelease(
        long id, String tagName, String name, String body, Instant publishedAt,
        boolean draft, boolean prerelease, List<Asset> assets
) {
    /** {@code digest} is GitHub's "sha256:&lt;hex&gt;" string when it provides one, else null. */
    public record Asset(long id, String name, long size, String state, String browserDownloadUrl, String digest) {}
}
