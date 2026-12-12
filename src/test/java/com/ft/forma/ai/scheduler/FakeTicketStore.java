package com.ft.forma.ai.scheduler;

import com.ft.forma.entity.identity.UserPlan;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * In-memory stand-in for the PostgreSQL ticket store (test seam). It follows the same rules as
 * {@link PostgresTicketStore}: user limit, queue depth, FREE share, priority + aging through
 * {@link AiJobQueuePolicy}, grant lease, execution lease, wait deadline. Everything is synchronized
 * the way the advisory lock serialises the real one. It does NOT prove SQL or cross-process behaviour.
 */
final class FakeTicketStore implements TicketStore {

    static final class FakeClock extends Clock {
        private long millis = 1_000_000L;
        synchronized void advance(long ms) { millis += ms; }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public synchronized Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public synchronized long millis() { return millis; }
    }

    static final class Row {
        UUID id; UUID userId; UserPlan plan; String feature; int boost; String owner;
        long enqueuedAt; long deadlineAt; long leaseUntil; long finishedAt;
        AiJobStatus status; String outcome; int attempts;
    }

    final Map<UUID, Row> rows = new LinkedHashMap<>();
    final Clock clock;
    final AiSchedulerSettings settings;
    boolean failEnqueue;

    FakeTicketStore(Clock clock, AiSchedulerSettings settings) {
        this.clock = clock;
        this.settings = settings;
    }

    // ---------------------------------------------------------------- TicketStore

    @Override
    public synchronized Enqueued enqueue(NewTicket t) {
        if (failEnqueue) throw new IllegalStateException("db down");
        reap();
        UUID id = UUID.randomUUID();
        if (count(t.userId(), AiJobStatus.IN_FLIGHT) >= settings.maxActivePerUser()) {
            insert(id, t, AiJobStatus.REJECTED, "USER_LIMIT");
            return new Enqueued(Admission.USER_LIMIT, id, AiJobStatus.REJECTED);
        }
        boolean free = t.plan() == UserPlan.FREE;
        if (countStatus(AiJobStatus.QUEUED, null) >= settings.maxQueueDepth()
                || (free && countStatus(AiJobStatus.QUEUED, UserPlan.FREE) >= settings.maxFreeQueueDepth())) {
            insert(id, t, AiJobStatus.REJECTED, "QUEUE_FULL");
            return new Enqueued(Admission.QUEUE_FULL, id, AiJobStatus.REJECTED);
        }
        insert(id, t, AiJobStatus.QUEUED, null);
        dispatch();
        return new Enqueued(Admission.ACCEPTED, id, rows.get(id).status);
    }

    @Override
    public synchronized AiJobStatus poll(UUID id) {
        Row r = rows.get(id);
        if (r == null) return null;
        if (r.status == AiJobStatus.QUEUED) {
            reap();
            dispatch();
        }
        return r.status;
    }

    @Override
    public synchronized boolean start(UUID id) {
        Row r = rows.get(id);
        if (r == null || r.status != AiJobStatus.GRANTED || r.leaseUntil <= clock.millis()) return false;
        r.status = AiJobStatus.RUNNING;
        r.leaseUntil = clock.millis() + settings.executionLease().toMillis();
        return true;
    }

    @Override
    public synchronized boolean abandon(UUID id, AiJobStatus terminal, String outcome) {
        Row r = rows.get(id);
        if (r == null || (r.status != AiJobStatus.QUEUED && r.status != AiJobStatus.GRANTED)) return false;
        end(r, terminal, outcome);
        return true;
    }

    @Override
    public synchronized void finish(UUID id, AiJobStatus terminal, String outcome) {
        Row r = rows.get(id);
        if (r == null || (r.status != AiJobStatus.GRANTED && r.status != AiJobStatus.RUNNING)) return;
        end(r, terminal, outcome);
    }

    @Override
    public synchronized int cleanup() {
        long limit = clock.millis() - settings.retention().toMillis();
        List<UUID> old = new ArrayList<>();
        for (Row r : rows.values()) if (r.status.isTerminal() && r.finishedAt < limit) old.add(r.id);
        old.forEach(rows::remove);
        return old.size();
    }

    // ---------------------------------------------------------------- helpers for tests

    synchronized AiJobStatus statusOf(UUID id) { return rows.get(id).status; }

    synchronized long slotsInUse() { return countStatus(AiJobStatus.GRANTED, null) + countStatus(AiJobStatus.RUNNING, null); }

    synchronized long queued() { return countStatus(AiJobStatus.QUEUED, null); }

    synchronized List<Row> byStatus(AiJobStatus s) {
        List<Row> out = new ArrayList<>();
        for (Row r : rows.values()) if (r.status == s) out.add(r);
        return out;
    }

    synchronized Row only() {
        if (rows.size() != 1) throw new AssertionError("expected exactly one ticket, found " + rows.size());
        return rows.values().iterator().next();
    }

    /** A job another instance is already running (holds one slot). */
    synchronized UUID occupySlot(UserPlan plan) {
        Enqueued e = enqueue(ticket(UUID.randomUUID(), plan, "COACH_CHAT"));
        if (e.status() != AiJobStatus.GRANTED) throw new AssertionError("slot was not free");
        if (!start(e.ticketId())) throw new AssertionError("could not start");
        return e.ticketId();
    }

    NewTicket ticket(UUID userId, UserPlan plan, String feature) {
        return new NewTicket(userId, plan, feature, "TEXT",
                AiJobQueuePolicy.boostSeconds(plan, settings.premiumHeadStartSeconds()),
                settings.maxWaitFor(feature), "other-instance");
    }

    // ---------------------------------------------------------------- the rules

    private void insert(UUID id, NewTicket t, AiJobStatus status, String outcome) {
        Row r = new Row();
        r.id = id; r.userId = t.userId(); r.plan = t.plan(); r.feature = t.feature(); r.boost = t.boostSeconds();
        r.owner = t.ownerInstance(); r.enqueuedAt = clock.millis(); r.deadlineAt = clock.millis() + t.maxWait().toMillis();
        r.status = status; r.outcome = outcome;
        if (status.isTerminal()) r.finishedAt = clock.millis();
        rows.put(id, r);
    }

    private void end(Row r, AiJobStatus terminal, String outcome) {
        r.status = terminal; r.outcome = outcome; r.finishedAt = clock.millis();
    }

    private void reap() {
        long now = clock.millis();
        for (Row r : rows.values()) {
            if ((r.status == AiJobStatus.GRANTED || r.status == AiJobStatus.RUNNING) && r.leaseUntil <= now) {
                end(r, AiJobStatus.EXPIRED, "LEASE_EXPIRED");
            } else if (r.status == AiJobStatus.QUEUED && r.deadlineAt <= now) {
                end(r, AiJobStatus.TIMED_OUT, "WAIT_EXPIRED");
            }
        }
    }

    private void dispatch() {
        long free = settings.maxConcurrent() - slotsInUse();
        if (free <= 0) return;
        List<AiJobQueuePolicy.Candidate> c = new ArrayList<>();
        for (Row r : rows.values()) {
            if (r.status == AiJobStatus.QUEUED) {
                c.add(new AiJobQueuePolicy.Candidate(r.id, (clock.millis() - r.enqueuedAt) / 1000.0, r.boost));
            }
        }
        for (UUID id : AiJobQueuePolicy.pick(c, (int) free)) {
            Row r = rows.get(id);
            r.status = AiJobStatus.GRANTED;
            r.attempts++;
            r.leaseUntil = clock.millis() + settings.grantLease().toMillis();
        }
    }

    private long count(UUID user, List<AiJobStatus> statuses) {
        long n = 0;
        for (Row r : rows.values()) if (r.userId.equals(user) && statuses.contains(r.status)) n++;
        return n;
    }

    private long countStatus(AiJobStatus s, UserPlan plan) {
        long n = 0;
        for (Row r : rows.values()) if (r.status == s && (plan == null || r.plan == plan)) n++;
        return n;
    }
}
