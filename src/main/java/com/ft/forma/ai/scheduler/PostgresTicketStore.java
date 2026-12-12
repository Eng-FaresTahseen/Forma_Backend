package com.ft.forma.ai.scheduler;

import com.ft.forma.repository.common.AiJobRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL implementation of {@link TicketStore}.
 *
 * Coordination model
 *  - One transaction-level advisory lock ({@link #LOCK_KEY}) serialises "admission" and "dispatch"
 *    across every backend instance. It is held only for a few short statements and is released at
 *    commit, so it works through transaction poolers (PgBouncer/Supabase) and never spans an AI call.
 *    Enqueue waits for the lock (admission must be exact); poll only TRIES it (if another instance is
 *    dispatching right now, it will grant this ticket too, so nothing is lost by skipping).
 *  - Dispatch (lock held): expire stale leases and waits, count the slots in use, read the QUEUED
 *    tickets (FOR UPDATE SKIP LOCKED), rank them with {@link AiJobQueuePolicy} and grant the best
 *    ones up to maxConcurrent. Rows are only ever moved by conditional UPDATEs.
 *  - A grant is a state change on a ticket, not a hand-over of work: only the owning instance (which
 *    holds the prompt in memory) polls the ticket and runs it. A ticket whose owner disappeared is
 *    NEVER re-queued; its grant lease simply expires and the slot is reclaimed.
 */
public class PostgresTicketStore implements TicketStore {

    private static final Logger log = LoggerFactory.getLogger(PostgresTicketStore.class);

    /** Arbitrary constant namespace for the advisory lock ("FORMASCH"). */
    static final long LOCK_KEY = 0x464F524D41534348L;
    private static final int CLEANUP_BATCH = 200;

    private final AiJobRepository repo;
    private final TransactionTemplate tx;
    private final AiSchedulerSettings settings;

    public PostgresTicketStore(AiJobRepository repo, PlatformTransactionManager txManager, AiSchedulerSettings settings) {
        this.repo = repo;
        this.tx = new TransactionTemplate(txManager);
        this.settings = settings;
    }

    @Override
    public Enqueued enqueue(NewTicket t) {
        return tx.execute(status -> {
            repo.lockScheduler(LOCK_KEY);
            reap();

            UUID id = UUID.randomUUID();
            String plan = t.plan().name();

            if (repo.countByUserIdAndStatusIn(t.userId(), AiJobStatus.IN_FLIGHT) >= settings.maxActivePerUser()) {
                reject(id, t, "USER_LIMIT");
                return new Enqueued(Admission.USER_LIMIT, id, AiJobStatus.REJECTED);
            }
            boolean free = "FREE".equals(plan);
            if (repo.countByStatus(AiJobStatus.QUEUED) >= settings.maxQueueDepth()
                    || (free && repo.countByStatusAndPlan(AiJobStatus.QUEUED, plan) >= settings.maxFreeQueueDepth())) {
                reject(id, t, "QUEUE_FULL");
                return new Enqueued(Admission.QUEUE_FULL, id, AiJobStatus.REJECTED);
            }

            repo.insertQueued(id, t.userId(), plan, t.feature(), t.capability(), t.boostSeconds(),
                    t.ownerInstance(), Math.max(1, t.maxWait().toMillis() / 1000.0));
            dispatch();
            AiJobStatus now = statusOf(id);
            return new Enqueued(Admission.ACCEPTED, id, now == null ? AiJobStatus.QUEUED : now);
        });
    }

    @Override
    public AiJobStatus poll(UUID ticketId) {
        return tx.execute(status -> {
            AiJobStatus current = statusOf(ticketId);
            if (current != AiJobStatus.QUEUED) return current; // granted/ended: nothing to dispatch for it
            if (!repo.dispatchPossible(settings.maxConcurrent())) return current; // saturated and healthy: stay cheap
            if (repo.tryLockScheduler(LOCK_KEY)) {
                reap();
                dispatch();
                current = statusOf(ticketId);
            }
            return current;
        });
    }

    @Override
    public boolean start(UUID ticketId) {
        Integer n = tx.execute(status -> repo.markRunning(ticketId, settings.executionLease().toMillis() / 1000.0));
        return n != null && n == 1;
    }

    @Override
    public boolean abandon(UUID ticketId, AiJobStatus terminal, String outcome) {
        Integer n = tx.execute(status -> repo.abandon(ticketId, terminal.name(), outcome));
        return n != null && n == 1;
    }

    @Override
    public void finish(UUID ticketId, AiJobStatus terminal, String outcome) {
        Integer n = tx.execute(status -> repo.finish(ticketId, terminal.name(), outcome));
        if (n == null || n == 0) {
            // Already ended by someone else (lease expired while the call ran). Nothing to release.
            log.info("AI ticket {} was already closed when its owner finished (lease expired?)", ticketId);
        }
    }

    @Override
    public int cleanup() {
        Integer n = tx.execute(status -> repo.deleteFinishedOlderThan(
                settings.retention().toMillis() / 1000.0, CLEANUP_BATCH));
        return n == null ? 0 : n;
    }

    // ---------------------------------------------------------------- inside the scheduler lock

    private void reap() {
        int leases = repo.expireLeases();
        int waits = repo.expireWaiting();
        if (leases > 0 || waits > 0) {
            log.warn("AI scheduler reclaimed {} expired lease(s) and {} expired wait(s)", leases, waits);
        }
    }

    private void dispatch() {
        long active = repo.countByStatusIn(AiJobStatus.HOLDING_SLOT);
        int free = (int) Math.min(Integer.MAX_VALUE, settings.maxConcurrent() - active);
        if (free <= 0) return;

        List<Object[]> rows = repo.lockQueued();
        if (rows.isEmpty()) return;
        List<AiJobQueuePolicy.Candidate> candidates = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            candidates.add(new AiJobQueuePolicy.Candidate(
                    toUuid(r[0]), ((Number) r[1]).doubleValue(), ((Number) r[2]).intValue()));
        }
        Collection<UUID> chosen = AiJobQueuePolicy.pick(candidates, free);
        if (!chosen.isEmpty()) {
            repo.grant(chosen, settings.grantLease().toMillis() / 1000.0);
        }
    }

    private void reject(UUID id, NewTicket t, String outcome) {
        repo.insertRejected(id, t.userId(), t.plan().name(), t.feature(), t.capability(), t.boostSeconds(),
                t.ownerInstance(), outcome);
        log.warn("AI scheduler rejected a request: reason={} plan={} feature={}", outcome, t.plan(), t.feature());
    }

    private AiJobStatus statusOf(UUID id) {
        Optional<String> s = repo.findStatusById(id);
        return s.map(AiJobStatus::valueOf).orElse(null);
    }

    private static UUID toUuid(Object o) {
        return o instanceof UUID u ? u : UUID.fromString(o.toString());
    }
}
