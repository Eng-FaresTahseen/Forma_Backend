package com.ft.forma.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small in-memory limiter for the endpoints that can be abused: login, signup,
 * refresh, joining a crew and the (paid) AI coach. Fixed window per client.
 *
 * It is per server instance. With several instances behind a load balancer,
 * move the counters to a shared store (for example Redis).
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private record Rule(String path, int max, long windowMs, boolean perUser) {}

    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("/api/auth/login", new Rule("/api/auth/login", 10, 60_000, false)),
            Map.entry("/api/auth/google", new Rule("/api/auth/google", 10, 60_000, false)),
            Map.entry("/api/auth/signup", new Rule("/api/auth/signup", 10, 60_000, false)),
            Map.entry("/api/auth/refresh", new Rule("/api/auth/refresh", 30, 60_000, false)),
            // Email verification: public, so per client address. The service adds per-account limits on top
            // (failed attempts per code, resend cooldown, hourly send cap).
            Map.entry("/api/auth/verify-email", new Rule("/api/auth/verify-email", 10, 60_000, false)),
            Map.entry("/api/auth/resend-verification", new Rule("/api/auth/resend-verification", 5, 60_000, false)),
            // Forgot password: public, per client address. The service adds per-account limits (cooldown, hourly cap,
            // failed attempts per code).
            Map.entry("/api/auth/forgot-password", new Rule("/api/auth/forgot-password", 5, 60_000, false)),
            Map.entry("/api/auth/reset-password", new Rule("/api/auth/reset-password", 10, 60_000, false)),
            // Guessing the current password with a stolen access token.
            Map.entry("/api/auth/change-password", new Rule("/api/auth/change-password", 5, 60_000, true)),
            Map.entry("/api/nutrition/estimate", new Rule("/api/nutrition/estimate", 10, 60_000, true)),
            Map.entry("/api/groups/join", new Rule("/api/groups/join", 10, 60_000, true)),
            Map.entry("/api/coach/chat", new Rule("/api/coach/chat", 20, 60_000, true)),
            Map.entry("/api/coach/food-analysis", new Rule("/api/coach/food-analysis", 5, 60_000, true)),
            // Support (2C-4A): new tickets and public messages, per user. Admin routes are not limited.
            Map.entry("/api/support/tickets", new Rule("/api/support/tickets", 10, 60_000, true)),
            Map.entry("/api/support/messages", new Rule("/api/support/messages", 30, 60_000, true)),
            // Redemption codes (2C-4B): brute-force protection. Strict per user (every attempt counts, valid or not).
            Map.entry("/api/redemption-codes/redeem", new Rule("/api/redemption-codes/redeem", 5, 60_000, true)),
            // App update sync (2C-5): ADMIN only, but each call hits the unauthenticated GitHub API (60 requests/hour per IP).
            Map.entry("/api/admin/app-updates/sync", new Rule("/api/admin/app-updates/sync", 5, 60_000, true))
    );

    /** Additional per-IP rule applied on top of the per-user rule of the same path (a user cannot dodge it with many accounts). */
    private static final Map<String, Rule> IP_RULES = Map.of(
            "/api/redemption-codes/redeem", new Rule("/api/redemption-codes/redeem", 20, 60_000, false)
    );

    private static final int CLEANUP_THRESHOLD = 10_000;

    private static final class Window {
        long start;
        int count;
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {

        Rule rule = null;
        if ("POST".equals(request.getMethod())) {
            String uri = request.getRequestURI();
            rule = RULES.get(uri);
            // Sending a message inside a saved conversation shares the chat budget.
            if (rule == null && uri.startsWith("/api/coach/conversations/") && uri.endsWith("/messages")) {
                rule = RULES.get("/api/coach/chat");
            }
            // Public messages on a support ticket share one per-user budget.
            if (rule == null && uri.startsWith("/api/support/tickets/") && uri.endsWith("/messages")) {
                rule = RULES.get("/api/support/messages");
            }
        }
        if (rule == null) {
            chain.doFilter(request, response);
            return;
        }

        String who = null;
        if (rule.perUser()) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof String s) who = "u:" + s;
        }
        if (who == null) who = "ip:" + clientIp(request);

        long now = System.currentTimeMillis();
        long[] retryAfterSeconds = {1};

        if (windows.size() > CLEANUP_THRESHOLD) {
            windows.values().removeIf(w -> now - w.start > 60_000);
        }

        boolean allowed = hit(rule, who, now, retryAfterSeconds);
        Rule ipRule = IP_RULES.get(rule.path());
        if (ipRule != null) {
            // Evaluated even when the user rule already refused, so both counters keep counting attempts.
            boolean ipAllowed = hit(ipRule, "ip:" + clientIp(request), now, retryAfterSeconds);
            allowed = allowed && ipAllowed;
        }

        if (!allowed) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds[0]));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(
                    "{\"status\":429,\"error\":\"TOO_MANY_REQUESTS\","
                            + "\"message\":\"Too many attempts. Please wait a moment.\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    /** Counts one attempt in the fixed window of (rule, who); returns false when the window is over its limit. */
    private boolean hit(Rule rule, String who, long now, long[] retryAfterSeconds) {
        Window w = windows.computeIfAbsent(rule.path() + "|" + who, k -> new Window());
        synchronized (w) {
            if (now - w.start >= rule.windowMs()) {
                w.start = now;
                w.count = 0;
            }
            w.count++;
            retryAfterSeconds[0] = Math.max(retryAfterSeconds[0], Math.max(1, (rule.windowMs() - (now - w.start)) / 1000));
            return w.count <= rule.max();
        }
    }

    /**
     * Behind a proxy the real client is the LAST address the proxy appended to
     * X-Forwarded-For (earlier entries can be written by the client itself).
     */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] parts = forwarded.split(",");
            return parts[parts.length - 1].trim();
        }
        return request.getRemoteAddr();
    }
}
