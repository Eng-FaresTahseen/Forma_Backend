package com.ft.forma.ai;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers which models / providers are resting. Rate limits and bad model names rest ONE
 * model; rejected credentials rest the WHOLE provider.
 *
 * IMPORTANT: state is in memory, per running instance. On a platform that runs several
 * instances each learns separately (a rested model may be retried once per instance). That is
 * only an efficiency loss: correctness never depends on it, and the daily user quota is in
 * PostgreSQL.
 */
public final class ProviderHealthTracker {

    private static final Duration MAX_REST = Duration.ofMinutes(15);

    private final Clock clock;
    private final Map<String, Long> modelUntil = new ConcurrentHashMap<>();
    private final Map<AiProviderType, Long> providerUntil = new ConcurrentHashMap<>();

    public ProviderHealthTracker(Clock clock) {
        this.clock = clock;
    }

    public boolean isAvailable(ModelSpec spec) {
        long now = clock.millis();
        return modelUntil.getOrDefault(spec.id(), 0L) <= now
                && providerUntil.getOrDefault(spec.provider(), 0L) <= now;
    }

    public void markRateLimited(ModelSpec spec, Duration rest) {
        restModel(spec, rest);
    }

    public void markBadRequest(ModelSpec spec, Duration rest) {
        restModel(spec, rest);
    }

    public void markTransient(ModelSpec spec, Duration rest) {
        restModel(spec, rest);
    }

    public void markAuthFailed(AiProviderType provider, Duration rest) {
        long until = clock.millis() + cap(rest).toMillis();
        providerUntil.merge(provider, until, Math::max);
    }

    /** Milliseconds until the model may be used again (0 = available now). */
    public long restingMillis(ModelSpec spec) {
        long now = clock.millis();
        long until = Math.max(modelUntil.getOrDefault(spec.id(), 0L),
                providerUntil.getOrDefault(spec.provider(), 0L));
        return Math.max(0, until - now);
    }

    private void restModel(ModelSpec spec, Duration rest) {
        long until = clock.millis() + cap(rest).toMillis();
        // max(): a short rest must never shorten a longer one that is already running
        modelUntil.merge(spec.id(), until, Math::max);
    }

    private static Duration cap(Duration d) {
        if (d == null || d.isNegative()) return Duration.ZERO;
        return d.compareTo(MAX_REST) > 0 ? MAX_REST : d;
    }
}
