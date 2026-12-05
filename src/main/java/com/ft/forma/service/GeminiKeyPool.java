package com.ft.forma.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * A pool of Gemini API keys.
 *
 *  - Requests are spread round-robin over the keys.
 *  - A key that answers 429 (quota) rests for a short while; a key that answers 401/403
 *    (invalid, revoked, no access) rests for longer. Requests move on to the next key.
 *  - Keys are only ever identified as "#1", "#2"... in logs, never printed.
 *
 * Keys come from coach.api-keys: a comma-separated list (GEMINI_API_KEYS). A single
 * GEMINI_API_KEY still works.
 */
@Component
public class GeminiKeyPool {

    public record PoolKey(int number, String value) {}

    private static final Logger log = LoggerFactory.getLogger(GeminiKeyPool.class);

    private final List<String> keys;
    private final AtomicLongArray restingUntil; // epoch millis per key
    private final AtomicInteger next = new AtomicInteger();
    private final long rateLimitRestMs;
    private final long invalidRestMs;

    public GeminiKeyPool(
            @Value("${coach.api-keys:}") String raw,
            @Value("${coach.key-cooldown-seconds:60}") long rateLimitRestSeconds,
            @Value("${coach.invalid-key-cooldown-seconds:600}") long invalidRestSeconds
    ) {
        Set<String> unique = new LinkedHashSet<>();
        if (raw != null) {
            for (String part : raw.split("[,;\\s]+")) {
                if (!part.isBlank()) unique.add(part.trim());
            }
        }
        this.keys = List.copyOf(unique);
        this.restingUntil = new AtomicLongArray(keys.size());
        this.rateLimitRestMs = Math.max(1, rateLimitRestSeconds) * 1000L;
        this.invalidRestMs = Math.max(1, invalidRestSeconds) * 1000L;

        log.info("Gemini key pool ready with {} key(s)", keys.size());
    }

    public boolean isEmpty() {
        return keys.isEmpty();
    }

    public int size() {
        return keys.size();
    }

    /**
     * The keys to try for ONE request, best first. Starts at a rotating position so load is
     * spread. Keys that are resting are skipped; if every key is resting they are all
     * returned anyway (the rest time is only a guess, and failing outright is worse).
     */
    public List<PoolKey> attemptOrder() {
        int n = keys.size();
        if (n == 0) return List.of();

        int start = Math.floorMod(next.getAndIncrement(), n);
        long now = System.currentTimeMillis();

        List<PoolKey> ready = new ArrayList<>();
        List<PoolKey> resting = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int idx = (start + i) % n;
            PoolKey key = new PoolKey(idx + 1, keys.get(idx));
            if (restingUntil.get(idx) <= now) ready.add(key);
            else resting.add(key);
        }
        return ready.isEmpty() ? resting : ready;
    }

    public void markRateLimited(PoolKey key) {
        // max(): a 429 arriving while the key is already resting as invalid must not shorten that rest
        restingUntil.accumulateAndGet(key.number() - 1, System.currentTimeMillis() + rateLimitRestMs, Math::max);
        log.info("Gemini key #{} hit its quota (HTTP 429); resting for {}s", key.number(), rateLimitRestMs / 1000);
    }

    public void markInvalid(PoolKey key, int status, String providerMessage) {
        restingUntil.accumulateAndGet(key.number() - 1, System.currentTimeMillis() + invalidRestMs, Math::max);
        log.warn("Gemini key #{} was rejected (HTTP {}: {}); skipping it for {}s. Check or replace this key.",
                key.number(), status, providerMessage, invalidRestMs / 1000);
    }
}
