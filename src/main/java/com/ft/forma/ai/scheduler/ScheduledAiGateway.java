package com.ft.forma.ai.scheduler;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiGateway;
import com.ft.forma.ai.AiProviderException;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.AiResponse;
import com.ft.forma.ai.AiRouter;
import com.ft.forma.ai.AiUnavailableException;
import com.ft.forma.entity.identity.UserPlan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The scheduling boundary in front of {@link AiRouter} (Milestone 2C-1).
 *
 * One call = one ticket:
 *   enqueue -> wait (bounded, polling a short transaction) -> GRANTED -> start -> router.generate -> finish.
 *
 * Guarantees
 *  - Execution happens in the calling thread of the instance that holds the prompt; the database only
 *    coordinates WHEN (global concurrency, Premium priority + Free aging). No raw prompt, image or answer
 *    is ever persisted.
 *  - The wait is bounded ({@code maxWait}); a full queue, an expired wait or a per-user overload becomes
 *    an {@link AiUnavailableException} (OVERLOADED -> 503, TOO_MANY_REQUESTS -> 429) that the feature
 *    services already translate. The scheduler never touches quota: whoever reserved a message still
 *    refunds it exactly once when this method throws.
 *  - The slot is released in every terminal path (success, provider failure, interruption, unexpected
 *    error). If even that DB write fails, the lease expires and the slot is reclaimed.
 *  - No database connection is held while waiting or while the provider runs.
 *  - Not tied to a servlet request: a client that disconnects cannot be detected while the servlet thread is
 *    blocked, so its job still runs to completion (bounded by maxWait + the router's total budget).
 */
public class ScheduledAiGateway implements AiGateway {

    /** Sleeping seam (tests do not really sleep). */
    @FunctionalInterface
    public interface Sleeper { void sleep(long millis) throws InterruptedException; }

    static final String WAIT_EXPIRED_MESSAGE = "The AI service is busy. Please try again in a moment.";
    static final String QUEUE_FULL_MESSAGE = "The AI service is at capacity. Please try again in a moment.";
    static final String USER_LIMIT_MESSAGE = "You already have AI requests in progress. Please wait for them to finish.";

    private static final Logger log = LoggerFactory.getLogger(ScheduledAiGateway.class);
    private static final Duration CLEANUP_EVERY = Duration.ofMinutes(10);

    private final AiRouter router;
    private final TicketStore store;
    private final AiSchedulerSettings settings;
    private final String instanceId;
    private final Clock clock;
    private final Sleeper sleeper;

    private volatile long lastCleanupMillis;

    public ScheduledAiGateway(AiRouter router, TicketStore store, AiSchedulerSettings settings,
                              String instanceId, Clock clock, Sleeper sleeper) {
        this.router = router;
        this.store = store;
        this.settings = settings;
        this.instanceId = instanceId;
        this.clock = clock;
        this.sleeper = sleeper;
        this.lastCleanupMillis = clock.millis();
    }

    @Override
    public boolean hasConfiguredProvider(UserPlan plan, AiCapability capability) {
        return router.hasConfiguredProvider(plan, capability);
    }

    @Override
    public AiResponse generate(AiRouter.CallContext ctx, AiRequest request) {
        if (!settings.enabled()) {
            return router.generate(ctx, request); // emergency bypass: ai.scheduler.enabled=false
        }

        Duration maxWait = settings.maxWaitFor(ctx.feature());
        long waitStart = clock.millis();
        TicketStore.Enqueued enq;
        try {
            enq = store.enqueue(new TicketStore.NewTicket(
                    ctx.userId(), ctx.plan(), ctx.feature(), request.capability().name(),
                    AiJobQueuePolicy.boostSeconds(ctx.plan(), settings.premiumHeadStartSeconds()),
                    maxWait, instanceId));
        } catch (RuntimeException e) {
            // Fail closed: without the shared queue the global limit cannot be enforced.
            log.error("AI scheduler could not enqueue a request: {}", e.getClass().getSimpleName());
            throw new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, WAIT_EXPIRED_MESSAGE);
        }

        switch (enq.admission()) {
            case USER_LIMIT -> throw new AiUnavailableException(
                    AiUnavailableException.Reason.TOO_MANY_REQUESTS, USER_LIMIT_MESSAGE);
            case QUEUE_FULL -> throw new AiUnavailableException(
                    AiUnavailableException.Reason.OVERLOADED, QUEUE_FULL_MESSAGE);
            default -> { /* accepted */ }
        }

        UUID id = enq.ticketId();
        boolean released = false; // the ticket has reached a terminal state we wrote ourselves
        try {
            AiJobStatus status = enq.status();
            long deadline = waitStart + maxWait.toMillis();

            while (status != AiJobStatus.GRANTED) {
                if (status == null || status.isTerminal()) {
                    released = true; // someone else (reaper) ended it; nothing left to release
                    log.warn("AI ticket ended while waiting: status={} feature={} plan={}", status, ctx.feature(), ctx.plan());
                    throw new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, WAIT_EXPIRED_MESSAGE);
                }
                if (clock.millis() >= deadline) {
                    if (abandonSafe(id)) {
                        released = true;
                        log.warn("AI wait expired after {} ms: feature={} plan={}",
                                clock.millis() - waitStart, ctx.feature(), ctx.plan());
                        throw new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, WAIT_EXPIRED_MESSAGE);
                    }
                    status = pollSafe(id, status); // it was granted (or ended) at the last moment: re-evaluate
                    continue;
                }
                sleepOnce(Math.min(jittered(), Math.max(1, deadline - clock.millis())));
                status = pollSafe(id, status);
            }

            if (!startSafe(id)) {
                released = true; // the grant lease lapsed before we started: the reaper owns the ticket now
                log.warn("AI grant was lost before start: feature={} plan={}", ctx.feature(), ctx.plan());
                throw new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, WAIT_EXPIRED_MESSAGE);
            }

            long queueMs = clock.millis() - waitStart;
            try {
                AiResponse r = router.generate(ctx, request);
                released = true;
                closeTicket(id, AiJobStatus.COMPLETED, "SUCCESS");
                log.debug("AI job done: feature={} plan={} queueMs={}", ctx.feature(), ctx.plan(), queueMs);
                return r;
            } catch (AiProviderException e) {
                released = true;
                closeTicket(id, AiJobStatus.FAILED, "PROVIDER_BLOCKED");
                throw e;
            } catch (AiUnavailableException e) {
                released = true;
                closeTicket(id, AiJobStatus.FAILED, "UNAVAILABLE_" + e.reason().name());
                throw e;
            } catch (RuntimeException | Error e) {
                released = true;
                closeTicket(id, AiJobStatus.FAILED, "ERROR");
                throw e;
            }
        } finally {
            if (!released) {
                // Interrupted, or something unexpected: give the slot/queue place back right now.
                try {
                    if (!store.abandon(id, AiJobStatus.CANCELLED, "CALLER_GONE")) { // QUEUED/GRANTED
                        store.finish(id, AiJobStatus.CANCELLED, "CALLER_GONE");     // RUNNING
                    }
                } catch (RuntimeException e) {
                    log.warn("AI ticket release failed (the lease will expire): {}", e.getClass().getSimpleName());
                }
            }
            maybeCleanup();
        }
    }

    /**
     * Writes the end state and frees the slot. A failed write is only logged: the execution lease is the
     * safety net that reclaims the slot, and the caller must still get its real answer or exception.
     */
    private void closeTicket(UUID id, AiJobStatus terminal, String outcome) {
        try {
            store.finish(id, terminal, outcome);
        } catch (RuntimeException e) {
            log.warn("AI ticket could not be closed (the lease will expire): {}", e.getClass().getSimpleName());
        }
    }

    /** A database hiccup while polling must not fail the request: keep waiting until the deadline. */
    private AiJobStatus pollSafe(UUID id, AiJobStatus last) {
        try {
            return store.poll(id);
        } catch (RuntimeException e) {
            log.warn("AI ticket poll failed (will retry until the wait deadline): {}", e.getClass().getSimpleName());
            return last;
        }
    }

    private boolean abandonSafe(UUID id) {
        try {
            return store.abandon(id, AiJobStatus.TIMED_OUT, "WAIT_EXPIRED");
        } catch (RuntimeException e) {
            log.warn("AI ticket could not be marked timed out (the wait deadline reaps it): {}", e.getClass().getSimpleName());
            return true; // the caller's wait is over either way; the database deadline reaps the ticket
        }
    }

    /** False when the grant is gone or the write failed; an expired grant is reclaimed by the reaper. */
    private boolean startSafe(UUID id) {
        try {
            return store.start(id);
        } catch (RuntimeException e) {
            log.warn("AI ticket could not be started: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private void sleepOnce(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // finally{} releases the ticket (released is still false)
            throw new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, WAIT_EXPIRED_MESSAGE);
        }
    }

    private long jittered() {
        long base = settings.pollInterval().toMillis();
        return base + ThreadLocalRandom.current().nextLong(Math.max(1, base / 4));
    }

    private void maybeCleanup() {
        long now = clock.millis();
        if (now - lastCleanupMillis < CLEANUP_EVERY.toMillis()) return;
        lastCleanupMillis = now; // per instance; only a throttle, correctness never depends on it
        try {
            int n = store.cleanup();
            if (n > 0) log.info("AI scheduler removed {} finished ticket(s) past retention", n);
        } catch (RuntimeException e) {
            log.warn("AI scheduler cleanup skipped: {}", e.getClass().getSimpleName());
        }
    }
}
