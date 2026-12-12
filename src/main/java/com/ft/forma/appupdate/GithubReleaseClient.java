package com.ft.forma.appupdate;

import java.util.Optional;

/** Seam over the GitHub REST API so the sync can be tested without a network. */
public interface GithubReleaseClient {

    /**
     * The latest published (non-draft, non-prerelease) release of a public repository, or empty when the repository
     * has none (or does not exist). Throws {@link GithubUnavailableException} for network, rate-limit or format errors.
     */
    Optional<GithubRelease> fetchLatest(String owner, String repo);
}
