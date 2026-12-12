package com.ft.forma.appupdate;

import com.fasterxml.jackson.databind.JsonNode;
import com.ft.forma.config.JsonSupport;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/** Turns the JSON of GitHub's "get the latest release" answer into a {@link GithubRelease}. */
final class GithubReleaseParser {
    private GithubReleaseParser() {}

    static GithubRelease parse(String json) {
        try {
            JsonNode r = JsonSupport.MAPPER.readTree(json);
            if (r == null || !r.isObject()) throw unreadable(null);
            long id = r.path("id").asLong(0);
            String tag = text(r, "tag_name");
            if (id <= 0 || tag == null) throw unreadable(null);
            String published = text(r, "published_at");
            Instant publishedAt = published == null ? null : Instant.parse(published);

            List<GithubRelease.Asset> assets = new ArrayList<>();
            JsonNode arr = r.path("assets");
            if (arr.isArray()) {
                for (JsonNode a : arr) {
                    long aid = a.path("id").asLong(0);
                    String name = text(a, "name");
                    if (aid <= 0 || name == null) continue;
                    assets.add(new GithubRelease.Asset(aid, name, a.path("size").asLong(0), text(a, "state"),
                            text(a, "browser_download_url"), text(a, "digest")));
                }
            }
            return new GithubRelease(id, tag, text(r, "name"), text(r, "body"), publishedAt,
                    r.path("draft").asBoolean(false), r.path("prerelease").asBoolean(false), assets);
        } catch (IOException | DateTimeParseException e) {
            throw unreadable(e);
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isTextual() ? v.asText() : null;
    }

    private static GithubUnavailableException unreadable(Exception cause) {
        return cause == null
                ? new GithubUnavailableException("GitHub returned an unreadable release.")
                : new GithubUnavailableException("GitHub returned an unreadable release.", cause);
    }
}
