package com.ft.forma.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Frees quota held by reservations whose process died (3C-2C). The database is the source of truth: each expired
 * reservation is released by the status-gated statement in {@link AiQuotaReservationService#releaseExpired}, one short
 * transaction each, so several instances (or a manual {@link #reapOnce}) can run together and each reservation is given
 * back exactly once. Uses the project's existing {@code @Scheduled} support (no new scheduler); if the application is
 * down nothing is released until it restarts (conservative: capacity stays blocked, never over-granted).
 */
@Component
public class AiQuotaReservationReaper {

    private static final Logger log = LoggerFactory.getLogger(AiQuotaReservationReaper.class);

    private final AiQuotaReservationService service;
    private final boolean enabled;
    private final int batch;
    private final Clock clock = Clock.systemUTC();

    public AiQuotaReservationReaper(AiQuotaReservationService service,
                                    @Value("${ai.quota.reaper-enabled:true}") boolean enabled,
                                    @Value("${ai.quota.reaper-batch:50}") int batch) {
        this.service = service;
        this.enabled = enabled;
        this.batch = Math.max(1, batch);
    }

    @Scheduled(fixedDelayString = "${ai.quota.reaper-interval-ms:60000}", initialDelayString = "${ai.quota.reaper-interval-ms:60000}")
    public void scheduled() {
        if (!enabled) return;
        try {
            int n = reapOnce(clock.instant());
            if (n > 0) log.info("Released {} expired AI quota reservation(s).", n);
        } catch (RuntimeException e) {
            log.warn("AI quota reaper failed: {}", e.getClass().getSimpleName());
        }
    }

    /** One bounded pass; returns how many reservations THIS call released. Safe to call explicitly. */
    public int reapOnce(Instant now) {
        int released = 0;
        for (UUID id : service.findExpiredIds(now, batch)) {
            try {
                if (service.releaseExpired(id, now)) released++;
            } catch (RuntimeException e) {
                log.warn("Could not release expired reservation {}: {}", id, e.getClass().getSimpleName());
            }
        }
        return released;
    }
}
