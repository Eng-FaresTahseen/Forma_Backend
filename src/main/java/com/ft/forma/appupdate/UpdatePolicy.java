package com.ft.forma.appupdate;

/**
 * The update rules, in one place.
 * <ul>
 *   <li>An update is available only when the latest stored versionCode is greater than the client's.</li>
 *   <li>It is mandatory when the client is below minimumSupportedVersionCode; otherwise the stored forceUpdate flag
 *       applies, and only to clients that are behind the latest release.</li>
 *   <li>A client that is up to date (or ahead) never gets an update or a force flag.</li>
 * </ul>
 */
public final class UpdatePolicy {
    private UpdatePolicy() {}

    public record Decision(boolean updateAvailable, boolean forceUpdate) {}

    public static Decision evaluate(int currentVersionCode, int latestVersionCode,
                                    int minimumSupportedVersionCode, boolean storedForceUpdate) {
        boolean available = latestVersionCode > currentVersionCode;
        if (!available) return new Decision(false, false);
        boolean force = currentVersionCode < minimumSupportedVersionCode || storedForceUpdate;
        return new Decision(true, force);
    }
}
