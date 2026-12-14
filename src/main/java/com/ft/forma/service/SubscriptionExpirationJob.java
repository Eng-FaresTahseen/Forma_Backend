package com.ft.forma.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Periodic expiry sweep (Milestone 3C-3C). Uses the project's existing {@code @Scheduled} support (same pattern as the AI quota
 * reaper); the interval is {@code subscription.expiration.interval-ms}. The database is the source of truth: each user is
 * processed in its own transaction under the user row lock, so several instances (or a manual {@link #runOnce}) can run together
 * and each expiry happens, and is audited, exactly once. If the application is down nothing is processed until it restarts; that
 * never grants anything, because entitlements already ignore an expired plan at read time. This job only ever closes
 * subscriptions: it cannot renew, extend or charge.
 */
@Component
public class SubscriptionExpirationJob {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionExpirationJob.class);

    private final SubscriptionExpirationService service;
    private final boolean enabled;
    private final int batch;
    private final int maxPasses;
    private final Clock clock = Clock.systemUTC();

    public SubscriptionExpirationJob(SubscriptionExpirationService service,
                                     @Value("${subscription.expiration.enabled:true}") boolean enabled,
                                     @Value("${subscription.expiration.batch:100}") int batch,
                                     @Value("${subscription.expiration.max-passes:10}") int maxPasses) {
        this.service = service;
        this.enabled = enabled;
        this.batch = Math.max(1, batch);
        this.maxPasses = Math.max(1, maxPasses);
    }

    @Scheduled(fixedDelayString = "${subscription.expiration.interval-ms:60000}",
            initialDelayString = "${subscription.expiration.initial-delay-ms:15000}")
    public void scheduled() {
        if (!enabled) return;
        try {
            int n = runOnce(clock.instant());
            if (n > 0) log.info("Expired {} subscription(s).", n);
        } catch (RuntimeException e) {
            log.warn("Subscription expiration sweep failed: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * Bounded sweep (at most {@code maxPasses} batches); returns how many users THIS call changed. A user is tried at most once per
     * call, so one that keeps failing cannot spin the loop. Safe to call explicitly.
     */
    public int runOnce(Instant now) {
        Set<UUID> attempted = new HashSet<>();
        int changed = 0;
        for (int pass = 0; pass < maxPasses; pass++) {
            Set<UUID> due = new java.util.LinkedHashSet<>(service.findDueUserIds(now, batch));
            due.removeAll(attempted);
            if (due.isEmpty()) break;
            for (UUID id : due) {
                attempted.add(id);
                try {
                    if (service.expireUser(id)) changed++;
                } catch (RuntimeException e) {
                    log.warn("Could not expire subscription of user {}: {}", id, e.getClass().getSimpleName());
                }
            }
        }
        return changed;
    }
}
