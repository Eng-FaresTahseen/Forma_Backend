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
    /** 3B-3: models the provider itself told us (Retry-After) not to call yet. Never attempted until it passes. */
    private final Map<String, Long> hardUntil = new ConcurrentHashMap<>();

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

    /** A 429 that carried Retry-After: rest the model AND refuse to call it at all until then (bounded by MAX_REST). */
    public void markRateLimitedHard(ModelSpec spec, Duration rest) {
        restModel(spec, rest);
        hardUntil.merge(spec.id(), clock.millis() + cap(rest).toMillis(), Math::max);
    }

    /** True while a provider-supplied Retry-After is still running for this model. */
    public boolean isHardResting(ModelSpec spec) {
        return hardUntil.getOrDefault(spec.id(), 0L) > clock.millis();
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
