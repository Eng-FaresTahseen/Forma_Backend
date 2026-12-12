package com.ft.forma.ai.scheduler;

import java.time.Duration;

/**
 * Tunable scheduler values (application.properties, prefix ai.scheduler.*). All are starting
 * points, not verified platform limits: tune them with real traffic and your providers' limits.
 *
 * @param enabled                 false = bypass the scheduler completely (emergency switch)
 * @param maxConcurrent           global in-flight provider operations across ALL instances
 * @param maxQueueDepth           global QUEUED tickets; beyond it new requests get 503
 * @param maxFreeQueueDepth       QUEUED tickets FREE users may hold; the rest of the queue is kept for PREMIUM
 * @param maxActivePerUser        QUEUED+GRANTED+RUNNING tickets one user may hold; beyond it 429
 * @param maxWait                 longest a caller waits for a slot (user-facing operations)
 * @param summaryMaxWait          longest a conversation summary waits (it is best effort, retried later)
 * @param pollInterval            how often a waiting caller checks its ticket (jittered)
 * @param grantLease              how long a granted slot may stay unstarted before it is reclaimed
 * @param executionLease          how long a started slot is held before it is reclaimed (must exceed the router budget)
 * @param premiumHeadStartSeconds a PREMIUM ticket is ranked as if it had already waited this long
 * @param retention               finished tickets are deleted after this long
 */
public record AiSchedulerSettings(
        boolean enabled,
        int maxConcurrent,
        int maxQueueDepth,
        int maxFreeQueueDepth,
        int maxActivePerUser,
        Duration maxWait,
        Duration summaryMaxWait,
        Duration pollInterval,
        Duration grantLease,
        Duration executionLease,
        int premiumHeadStartSeconds,
        Duration retention
) {
    public static final String SUMMARY_FEATURE = "COACH_SUMMARY";

    /** Clamps every value to a safe range; the executionLease is kept above the router's own budget. */
    public static AiSchedulerSettings normalized(
            boolean enabled, int maxConcurrent, int maxQueueDepth, int maxFreeQueueDepth, int maxActivePerUser,
            long maxWaitSeconds, long summaryMaxWaitSeconds, long pollMillis, long grantLeaseSeconds,
            long executionLeaseSeconds, long routerBudgetSeconds, int premiumHeadStartSeconds, long retentionHours) {
        int concurrent = Math.max(1, maxConcurrent);
        int queue = Math.max(1, maxQueueDepth);
        int freeQueue = Math.min(queue, Math.max(1, maxFreeQueueDepth));
        long exec = Math.max(executionLeaseSeconds, Math.max(5, routerBudgetSeconds) + 15);
        return new AiSchedulerSettings(
                enabled, concurrent, queue, freeQueue, Math.max(1, maxActivePerUser),
                Duration.ofSeconds(Math.max(1, maxWaitSeconds)),
                Duration.ofSeconds(Math.max(1, summaryMaxWaitSeconds)),
                Duration.ofMillis(Math.max(100, pollMillis)),
                Duration.ofSeconds(Math.max(3, grantLeaseSeconds)),
                Duration.ofSeconds(exec),
                Math.max(0, premiumHeadStartSeconds),
                Duration.ofHours(Math.max(1, retentionHours)));
    }

    public static AiSchedulerSettings defaults() {
        return normalized(true, 4, 40, 30, 3, 20, 5, 400, 10, 75, 55, 15, 24);
    }

    public Duration maxWaitFor(String feature) {
        return SUMMARY_FEATURE.equals(feature) ? summaryMaxWait : maxWait;
    }
}
