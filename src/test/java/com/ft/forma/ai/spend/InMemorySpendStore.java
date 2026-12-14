package com.ft.forma.ai.spend;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Test double with the SAME contract as PostgresSpendStore. One monitor stands in for PostgreSQL's row
 * locks: check-and-add per period row is atomic, a denial undoes the whole reservation, closing is
 * conditional on RESERVED. It proves the guard logic and the contract; it does NOT prove the SQL (see
 * docs/AI_SPEND_PROTECTION_3B3.md for the SQL verification checklist).
 */
public final class InMemorySpendStore implements SpendStore {

    public static final class Row {
        public BigDecimal reserved = BigDecimal.ZERO, settled = BigDecimal.ZERO, overrun = BigDecimal.ZERO;
        public long unknown, denied;
        public int warnLevel;
        public Instant firstHardStop;
        public BigDecimal committed() { return reserved.add(settled); }
    }

    public static final class Res {
        public UUID id, operationId;
        public int seq;
        public String provider, model, status, resolution;
        public BigDecimal reserved, actual, overrun;
        public boolean unknown;
        public LocalDate day, month;
        public Instant expiresAt;
    }

    private final Map<String, Row> rows = new HashMap<>();
    private final Map<UUID, Res> reservations = new LinkedHashMap<>();
    public boolean failing; // simulate a database outage

    public synchronized Row row(String scope, PeriodType t, LocalDate start) {
        return rows.get(scope + "|" + t + "|" + start);
    }

    public synchronized Res reservation(UUID id) { return reservations.get(id); }

    public synchronized List<Res> all() { return new ArrayList<>(reservations.values()); }

    private Row ensure(Key k) { return rows.computeIfAbsent(k.scope() + "|" + k.type() + "|" + k.start(), x -> new Row()); }

    private void check() { if (failing) throw new IllegalStateException("database down"); }

    @Override
    public synchronized ReserveResult reserve(ReserveCommand c) {
        check();
        for (Res r : reservations.values()) {
            if (r.operationId.equals(c.operationId()) && r.seq == c.attemptSeq()) {
                return new ReserveResult("RESERVED".equals(r.status) ? ReserveStatus.DUPLICATE_OPEN : ReserveStatus.DUPLICATE_CLOSED,
                        r.id, null, List.of());
            }
        }
        List<Key> keys = SpendStore.keys(c.provider(), c.day(), c.month(), c.ceilings());
        // all-or-nothing, like the rolled-back transaction
        for (Key k : keys) {
            Row r = ensure(k);
            if (k.ceiling() != null && r.committed().add(c.amountUsd()).compareTo(k.ceiling()) > 0) {
                return new ReserveResult(ReserveStatus.DENIED, null, k.scope() + ":" + k.type(), List.of());
            }
        }
        List<Crossing> crossings = new ArrayList<>();
        for (Key k : keys) {
            Row r = ensure(k);
            r.reserved = r.reserved.add(c.amountUsd());
            raise(k, r, c.warnPercents(), c.now(), crossings);
        }
        Res res = new Res();
        res.id = UUID.randomUUID(); res.operationId = c.operationId(); res.seq = c.attemptSeq(); res.provider = c.provider();
        res.model = c.model(); res.status = "RESERVED"; res.reserved = c.amountUsd(); res.day = c.day(); res.month = c.month();
        res.expiresAt = c.expiresAt();
        reservations.put(res.id, res);
        return new ReserveResult(ReserveStatus.GRANTED, res.id, null, crossings);
    }

    @Override
    public synchronized CloseResult close(CloseCommand c) {
        check();
        Res r = reservations.get(c.reservationId());
        if (r == null || !"RESERVED".equals(r.status)) return CloseResult.noop();
        BigDecimal actual = c.release() ? BigDecimal.ZERO : c.actualUsd();
        r.status = c.release() ? "RELEASED" : "SETTLED";
        r.actual = actual;
        r.overrun = actual.subtract(r.reserved).max(BigDecimal.ZERO);
        r.unknown = c.unknownCost();
        r.resolution = c.resolution();
        List<Crossing> crossings = new ArrayList<>();
        for (Key k : SpendStore.keys(r.provider, r.day, r.month, c.ceilingsForProvider().apply(r.provider))) {
            apply(k, r.reserved, actual, r.overrun, c.unknownCost(), c.warnPercents(), c.now(), crossings);
        }
        return new CloseResult(true, r.reserved, r.overrun, crossings);
    }

    @Override
    public synchronized CloseResult settleUnreserved(UnreservedCommand c) {
        check();
        for (Res r : reservations.values()) {
            if (r.operationId.equals(c.operationId()) && r.seq == c.attemptSeq()) return CloseResult.noop();
        }
        Res r = new Res();
        r.id = UUID.randomUUID(); r.operationId = c.operationId(); r.seq = c.attemptSeq(); r.provider = c.provider(); r.model = c.model();
        r.status = "SETTLED"; r.reserved = BigDecimal.ZERO; r.actual = c.actualUsd(); r.overrun = c.actualUsd(); r.resolution = "UNRESERVED";
        r.day = c.day(); r.month = c.month(); r.expiresAt = c.now();
        reservations.put(r.id, r);
        List<Crossing> crossings = new ArrayList<>();
        for (Key k : SpendStore.keys(c.provider(), c.day(), c.month(), c.ceilings())) {
            apply(k, BigDecimal.ZERO, c.actualUsd(), c.actualUsd(), false, c.warnPercents(), c.now(), crossings);
        }
        return new CloseResult(true, BigDecimal.ZERO, c.actualUsd(), crossings);
    }

    private void apply(Key k, BigDecimal reserved, BigDecimal actual, BigDecimal overrun, boolean unknown, List<Integer> warn,
                       Instant now, List<Crossing> crossings) {
        Row row = ensure(k);
        row.reserved = row.reserved.subtract(reserved).max(BigDecimal.ZERO);
        row.settled = row.settled.add(actual);
        row.overrun = row.overrun.add(overrun);
        if (unknown) row.unknown++;
        raise(k, row, warn, now, crossings);
    }

    private void raise(Key k, Row r, List<Integer> warn, Instant now, List<Crossing> crossings) {
        int level = SpendStore.levelFor(r.committed(), k.ceiling(), warn);
        if (level > r.warnLevel) {
            r.warnLevel = level;
            if (level >= 100 && r.firstHardStop == null) r.firstHardStop = now;
            crossings.add(new Crossing(k.scope(), k.type(), k.start(), level, r.committed(), k.ceiling()));
        }
    }

    @Override
    public synchronized List<OpenReservation> findExpired(Instant now, int limit) {
        check();
        List<OpenReservation> out = new ArrayList<>();
        for (Res r : reservations.values()) {
            if ("RESERVED".equals(r.status) && r.expiresAt.isBefore(now) && out.size() < limit) {
                out.add(new OpenReservation(r.id, r.operationId, r.seq, r.provider, r.model, r.reserved));
            }
        }
        return out;
    }

    @Override
    public synchronized void recordDenial(String scope, PeriodType type, LocalDate periodStart, Instant now) {
        ensure(new Key(scope, type, periodStart, null)).denied++;
    }
}
