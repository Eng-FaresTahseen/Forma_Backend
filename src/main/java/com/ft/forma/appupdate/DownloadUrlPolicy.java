package com.ft.forma.appupdate;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * The only URLs this application will store or redirect to: the GitHub release download of the configured repository,
 * exactly {@code https://github.com/<owner>/<repo>/releases/download/<tag>/<assetName>}. Anything else (other host,
 * http, credentials, port, query, fragment, extra or encoded path segments) is refused, so a redirect can never leave
 * GitHub's release downloads of the configured repository.
 */
public final class DownloadUrlPolicy {
    private DownloadUrlPolicy() {}

    static final String HOST = "github.com";
    static final int MAX_LENGTH = 1024;

    public static boolean isAllowed(String url, String owner, String repo, String assetName) {
        if (url == null || url.isEmpty() || url.length() > MAX_LENGTH) return false;
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c >= 0x7f || c == '\\') return false;
        }
        URI u;
        try {
            u = new URI(url);
        } catch (URISyntaxException e) {
            return false;
        }
        if (!"https".equalsIgnoreCase(u.getScheme())) return false;
        if (u.getRawUserInfo() != null || u.getRawQuery() != null || u.getRawFragment() != null) return false;
        if (u.getHost() == null || !HOST.equalsIgnoreCase(u.getHost())) return false;
        if (u.getPort() != -1 && u.getPort() != 443) return false;
        String path = u.getRawPath();
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("..")) return false;
        String[] seg = path.split("/", -1);
        // ["", owner, repo, "releases", "download", tag, asset]
        if (seg.length != 7 || !seg[0].isEmpty()) return false;
        if (!seg[1].equalsIgnoreCase(owner) || !seg[2].equalsIgnoreCase(repo)) return false;
        if (!seg[3].equals("releases") || !seg[4].equals("download")) return false;
        if (seg[5].isEmpty() || seg[5].equals(".")) return false;
        return seg[6].equals(assetName);
    }
}
