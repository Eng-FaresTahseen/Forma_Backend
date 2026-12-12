package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Picks a provider/model for a request and falls back when one is rate limited or failing.
 *
 *  1. chain = routing table for (plan, capability), keeping only providers that have a key;
 *  2. models that are resting (recent 429 / bad key) go to the END of the order, so healthy
 *     ones are tried first but a fully-resting chain is still attempted rather than failing;
 *  3. each candidate gets 1 + transientRetries tries for transient errors (no sleeping: a
 *     serverless request must not idle); every other failure moves straight on;
 *  4. at most maxCandidateAttempts candidates are tried and the whole call stays inside
 *     totalBudget so it ends before a platform timeout.
 *
 * Every attempt is reported to the {@link AiUsageRecorder}.
 * No Spring or HTTP here: pure logic, unit-tested with fake providers and a fake clock.
 */
public final class AiRouter implements AiGateway {

    public record Settings(
            int maxCandidateAttempts,
            int transientRetries,
            Duration rateLimitCooldown,
            Duration authCooldown,
            Duration badRequestCooldown,
            Duration transientCooldown,
            Duration totalBudget
    ) {
        public static Settings defaults() {
            return new Settings(3, 1,
                    Duration.ofSeconds(60), Duration.ofMinutes(10), Duration.ofMinutes(5),
                    Duration.ofSeconds(10), Duration.ofSeconds(55));
        }
    }

    public record CallContext(UUID userId, UserPlan plan, String feature) {}

    private final Map<AiProviderType, AiProvider> providers = new EnumMap<>(AiProviderType.class);
    private final RoutingTable table;
    private final ProviderHealthTracker health;
    private final Settings settings;
    private final AiUsageRecorder recorder;
    private final Clock clock;

    public AiRouter(List<AiProvider> providerList, RoutingTable table, ProviderHealthTracker health,
                    Settings settings, AiUsageRecorder recorder, Clock clock) {
        for (AiProvider p : providerList) providers.put(p.type(), p);
        this.table = table;
        this.health = health;
        this.settings = settings;
        this.recorder = recorder == null ? AiUsageRecorder.NOOP : recorder;
        this.clock = clock;
    }

    /** True when at least one model with a key exists for this plan and capability. */
    @Override
    public boolean hasConfiguredProvider(UserPlan plan, AiCapability capability) {
        return !configuredChain(plan, capability).isEmpty();
    }

    /** The models that would be tried, in order (for diagnostics and tests). */
    public List<ModelSpec> plannedOrder(UserPlan plan, AiCapability capability) {
        List<ModelSpec> ready = new ArrayList<>();
        List<ModelSpec> resting = new ArrayList<>();
        for (ModelSpec s : configuredChain(plan, capability)) {
            (health.isAvailable(s) ? ready : resting).add(s);
        }
        ready.addAll(resting);
        return ready;
    }

    @Override
    public AiResponse generate(CallContext ctx, AiRequest request) {
        List<ModelSpec> order = plannedOrder(ctx.plan(), request.capability());
        if (order.isEmpty()) {
            throw new AiUnavailableException(AiUnavailableException.Reason.NOT_CONFIGURED,
                    "No AI provider is configured for " + request.capability());
        }

        long deadline = clock.millis() + settings.totalBudget().toMillis();
        boolean sawRateLimit = false;
        boolean sawOther = false;
        int authFailures = 0;
        int attempts = 0;

        for (ModelSpec spec : order) {
            if (attempts >= settings.maxCandidateAttempts() || clock.millis() >= deadline) break;
            attempts++;
            AiProvider provider = providers.get(spec.provider());
            int tries = 0;

            while (true) {
                long t0 = clock.millis();
                try {
                    AiResponse r = provider.generate(request, spec.model());
                    long latency = clock.millis() - t0;
                    report(ctx, request, spec, true, null, r.inputTokens(), r.outputTokens(), latency);
                    return r.withLatency(latency);
                } catch (AiProviderException e) {
                    long latency = clock.millis() - t0;
                    report(ctx, request, spec, false, e.kind(), 0, 0, latency);
                    FailureKind kind = e.kind();

                    if (kind == FailureKind.BLOCKED) throw e; // content refusal: do not shop around

                    if (kind == FailureKind.TRANSIENT && tries++ < settings.transientRetries()
                            && clock.millis() < deadline) {
                        continue; // one quick retry of the same model
                    }

                    switch (kind) {
                        case RATE_LIMITED -> {
                            Duration rest = settings.rateLimitCooldown();
                            if (e.retryAfterSeconds() > 0) {
                                Duration hint = Duration.ofSeconds(e.retryAfterSeconds());
                                if (hint.compareTo(rest) > 0) rest = hint;
                            }
                            health.markRateLimited(spec, rest);
                            sawRateLimit = true;
                        }
                        case AUTH -> {
                            health.markAuthFailed(spec.provider(), settings.authCooldown());
                            authFailures++;
                        }
                        case BAD_REQUEST -> {
                            health.markBadRequest(spec, settings.badRequestCooldown());
                            sawOther = true;
                        }
                        default -> { // TRANSIENT (retries used up), INVALID_RESPONSE
                            health.markTransient(spec, settings.transientCooldown());
                            sawOther = true;
                        }
                    }
                    break; // next candidate
                }
            }
        }

        if (sawRateLimit) {
            throw new AiUnavailableException(AiUnavailableException.Reason.BUSY, "All AI models are busy");
        }
        if (authFailures > 0 && !sawOther) {
            throw new AiUnavailableException(AiUnavailableException.Reason.MISCONFIGURED,
                    "Every AI provider that was tried rejected its credentials");
        }
        throw new AiUnavailableException(AiUnavailableException.Reason.FAILED, "No AI model could answer");
    }

    private List<ModelSpec> configuredChain(UserPlan plan, AiCapability capability) {
        List<ModelSpec> out = new ArrayList<>();
        for (ModelSpec s : table.chain(plan, capability)) {
            // An image request may only ever reach a model that can see; never strip the image.
            if (capability == AiCapability.VISION && !s.supports(AiCapability.VISION)) continue;
            AiProvider p = providers.get(s.provider());
            if (p != null && p.isConfigured()) out.add(s);
        }
        return out;
    }

    private void report(CallContext ctx, AiRequest req, ModelSpec spec, boolean ok, FailureKind failure,
                        int in, int out, long latency) {
        try {
            recorder.record(new AiUsageRecorder.UsageRecord(
                    ctx.userId(), ctx.plan(), ctx.feature(), spec.provider(), spec.model(),
                    req.capability(), ok, failure, in, out, latency, Instant.ofEpochMilli(clock.millis())));
        } catch (RuntimeException ignored) {
            // usage tracking must never break an answer
        }
    }
}
