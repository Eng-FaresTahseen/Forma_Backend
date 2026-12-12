package com.ft.forma.appupdate;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * {@link GithubReleaseClient} on the JDK HttpClient (same approach as the AI providers; no new dependency).
 * Unauthenticated: the repository is public, so no GitHub credential exists anywhere in this application.
 * The host is fixed (api.github.com) and owner/repo come from validated configuration, so no request data reaches the
 * URL. Redirects are not followed. Nothing here runs at startup.
 */
@Component
public class JdkGithubReleaseClient implements GithubReleaseClient {

    private static final String API = "https://api.github.com/repos/";
    private static final int MAX_BODY_BYTES = 2 * 1024 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Override
    public Optional<GithubRelease> fetchLatest(String owner, String repo) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(API + owner + "/" + repo + "/releases/latest"))
                .timeout(TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "forma-backend")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            int status = resp.statusCode();
            byte[] data;
            try (InputStream in = resp.body()) {
                data = in.readNBytes(MAX_BODY_BYTES + 1);
            }
            if (status == 404) return Optional.empty();
            if (status != 200) throw new GithubUnavailableException("GitHub answered HTTP " + status + ".");
            if (data.length > MAX_BODY_BYTES) throw new GithubUnavailableException("GitHub answer too large.");
            return Optional.of(GithubReleaseParser.parse(new String(data, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new GithubUnavailableException("GitHub could not be reached.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GithubUnavailableException("Interrupted while contacting GitHub.", e);
        }
    }
}
