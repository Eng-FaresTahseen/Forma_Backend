package com.ft.forma.appupdate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which public GitHub repository and asset the update API trusts (Milestone 2C-5). Values come from the environment
 * (GITHUB_RELEASE_OWNER / _REPO / _ASSET_NAME); nothing is read or called at startup. Malformed values count as
 * "not configured", so they can never end up in a GitHub URL.
 */
@Component
public class AppUpdateConfig {

    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,38}");
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern ASSET = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final String owner;
    private final String repo;
    private final String assetName;

    @Autowired
    public AppUpdateConfig(@Value("${github.release.owner:}") String owner,
                           @Value("${github.release.repo:}") String repo,
                           @Value("${github.release.asset-name:}") String assetName) {
        this.owner = clean(owner);
        this.repo = clean(repo);
        this.assetName = clean(assetName);
    }

    private static String clean(String v) {
        return v == null ? "" : v.trim();
    }

    public boolean isConfigured() {
        return OWNER.matcher(owner).matches()
                && REPO.matcher(repo).matches() && !repo.equals(".") && !repo.equals("..")
                && ASSET.matcher(assetName).matches() && !assetName.equals(".") && !assetName.equals("..")
                && assetName.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    public String owner() { return owner; }
    public String repo() { return repo; }
    public String assetName() { return assetName; }
}
