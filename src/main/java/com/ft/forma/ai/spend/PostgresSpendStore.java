package com.ft.forma.ai.spend;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * PostgreSQL {@link SpendStore}. Concurrency model: a single conditional UPDATE per period row
 * ({@code ... WHERE reserved + settled + :amount <= :ceiling RETURNING ...}). PostgreSQL row-locks the
 * row for the rest of the transaction and re-checks the WHERE clause after waiting, so two
 * simultaneous reservations can never both squeeze under a ceiling, on one instance or many. No
 * advisory or session locks (works through PgBouncer/Supabase transaction pooling); each public method is
 * one REQUIRES_NEW transaction of a handful of statements and never spans a provider call.
 *
 * Rows are always touched in the order of {@link SpendStore#keys}, so transactions cannot deadlock.
 * A denial rolls the whole transaction back: either all four rows are reserved or none.
 */
public class PostgresSpendStore implements SpendStore {

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public PostgresSpendStore(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private static final String ENSURE_ROW = """
            INSERT INTO ai_spend_period (scope, period_type, period_start, reserved_usd, settled_usd, overrun_usd,
                                         unknown_cost_count, denied_count, warn_level, updated_at)
            VALUES (:scope, :type, :start, 0, 0, 0, 0, 0, 0, :now)
            ON CONFLICT (scope, period_type, period_start) DO NOTHING
            """;

    private static final String RESERVE_ROW_PREFIX = """
            UPDATE ai_spend_period SET reserved_usd = reserved_usd + :amount, updated_at = :now
            WHERE scope = :scope AND period_type = :type AND period_start = :start
            """;
    private static final String CEILING_CONDITION = " AND reserved_usd + settled_usd + :amount <= :ceiling";
    private static final String RETURNING = " RETURNING reserved_usd, settled_usd, warn_level";

    private static final String SETTLE_ROW = """
            UPDATE ai_spend_period SET reserved_usd = GREATEST(reserved_usd - :reserved, 0),
                   settled_usd = settled_usd + :actual, overrun_usd = overrun_usd + :overrun,
                   unknown_cost_count = unknown_cost_count + :unknown, updated_at = :now
            WHERE scope = :scope AND period_type = :type AND period_start = :start
            RETURNING reserved_usd, settled_usd, warn_level
            """;

    private static final String RAISE_LEVEL = """
            UPDATE ai_spend_period SET warn_level = :level,
                   first_hard_stop_at = CASE WHEN :level >= 100 THEN COALESCE(first_hard_stop_at, :now) ELSE first_hard_stop_at END
            WHERE scope = :scope AND period_type = :type AND period_start = :start AND warn_level < :level
            """;

    // ------------------------------------------------------------------ reserve

    @Override
    public ReserveResult reserve(ReserveCommand c) {
        return tx.execute(status -> {
            List<Key> keys = SpendStore.keys(c.provider(), c.day(), c.month(), c.ceilings());
            for (Key k : keys) ensureRow(k, c.now());

            UUID newId = UUID.randomUUID();
            int inserted = jdbc.update("""
                    INSERT INTO ai_spend_reservation (id, operation_id, attempt_seq, provider, model, status, reserved_usd,
                                                      unknown_cost, daily_start, monthly_start, created_at, expires_at)
                    VALUES (:id, :op, :seq, :provider, :model, 'RESERVED', :amount, FALSE, :day, :month, :now, :expires)
                    ON CONFLICT (operation_id, attempt_seq) DO NOTHING
                    """, new MapSqlParameterSource()
                    .addValue("id", newId).addValue("op", c.operationId()).addValue("seq", c.attemptSeq())
                    .addValue("provider", c.provider()).addValue("model", c.model()).addValue("amount", c.amountUsd())
                    .addValue("day", c.day()).addValue("month", c.month())
                    .addValue("now", ts(c.now())).addValue("expires", ts(c.expiresAt())));
            if (inserted == 0) { // idempotent: the same attempt was already reserved (retry of a lost response)
                var rows = jdbc.query("SELECT id, status FROM ai_spend_reservation WHERE operation_id = :op AND attempt_seq = :seq",
                        new MapSqlParameterSource("op", c.operationId()).addValue("seq", c.attemptSeq()),
                        (rs, i) -> new Object[]{rs.getObject("id", UUID.class), rs.getString("status")});
                if (rows.isEmpty()) return new ReserveResult(ReserveStatus.DUPLICATE_CLOSED, null, null, List.of());
                boolean open = "RESERVED".equals(rows.get(0)[1]);
                return new ReserveResult(open ? ReserveStatus.DUPLICATE_OPEN : ReserveStatus.DUPLICATE_CLOSED,
                        (UUID) rows.get(0)[0], null, List.of());
            }

            List<Crossing> crossings = new ArrayList<>();
            for (Key k : keys) {
                String sql = RESERVE_ROW_PREFIX + (k.ceiling() == null ? "" : CEILING_CONDITION) + RETURNING;
                MapSqlParameterSource p = keyParams(k, c.now()).addValue("amount", c.amountUsd());
                if (k.ceiling() != null) p.addValue("ceiling", k.ceiling());
                List<BigDecimal[]> res = jdbc.query(sql, p, (rs, i) ->
                        new BigDecimal[]{rs.getBigDecimal("reserved_usd"), rs.getBigDecimal("settled_usd"),
                                BigDecimal.valueOf(rs.getInt("warn_level"))});
                if (res.isEmpty()) { // ceiling would be exceeded: undo every row of this reservation
                    status.setRollbackOnly();
                    return new ReserveResult(ReserveStatus.DENIED, null, k.scope() + ":" + k.type(), List.of());
                }
                raise(k, res.get(0), c.warnPercents(), c.now(), crossings);
            }
            return new ReserveResult(ReserveStatus.GRANTED, newId, null, crossings);
        });
    }

    // ------------------------------------------------------------------ close (settle / release)

    @Override
    public CloseResult close(CloseCommand c) {
        CloseResult r = tx.execute(status -> {
            BigDecimal actual = c.release() ? BigDecimal.ZERO : c.actualUsd();
            var claimed = jdbc.query("""
                    UPDATE ai_spend_reservation SET status = :status, actual_usd = :actual,
                           overrun_usd = GREATEST(:actual - reserved_usd, 0), unknown_cost = :unknown,
                           resolution = :resolution, settled_at = :now
                    WHERE id = :id AND status = 'RESERVED'
                    RETURNING reserved_usd, overrun_usd, provider, daily_start, monthly_start
                    """, new MapSqlParameterSource().addValue("status", c.release() ? "RELEASED" : "SETTLED")
                            .addValue("actual", actual).addValue("unknown", c.unknownCost())
                            .addValue("resolution", c.resolution()).addValue("now", ts(c.now())).addValue("id", c.reservationId()),
                    (rs, i) -> new Object[]{rs.getBigDecimal("reserved_usd"), rs.getBigDecimal("overrun_usd"), rs.getString("provider"),
                            rs.getObject("daily_start", LocalDate.class), rs.getObject("monthly_start", LocalDate.class)});
            if (claimed.isEmpty()) return CloseResult.noop(); // already settled/released: exactly-once

            BigDecimal reserved = (BigDecimal) claimed.get(0)[0];
            BigDecimal overrun = (BigDecimal) claimed.get(0)[1];
            String provider = (String) claimed.get(0)[2];
            Ceilings ceilings = c.ceilingsForProvider().apply(provider);
            List<Crossing> crossings = new ArrayList<>();
            for (Key k : SpendStore.keys(provider, (LocalDate) claimed.get(0)[3], (LocalDate) claimed.get(0)[4], ceilings)) {
                applySettle(k, reserved, actual, overrun, c.unknownCost(), c.now(), c.warnPercents(), crossings);
            }
            return new CloseResult(true, reserved, overrun, crossings);
        });
        return r == null ? CloseResult.noop() : r;
    }

    @Override
    public CloseResult settleUnreserved(UnreservedCommand c) {
        CloseResult r = tx.execute(status -> {
            List<Key> keys = SpendStore.keys(c.provider(), c.day(), c.month(), c.ceilings());
            for (Key k : keys) ensureRow(k, c.now());
            int inserted = jdbc.update("""
                    INSERT INTO ai_spend_reservation (id, operation_id, attempt_seq, provider, model, status, reserved_usd, actual_usd,
                                                      overrun_usd, unknown_cost, resolution, daily_start, monthly_start, created_at, expires_at, settled_at)
                    VALUES (:id, :op, :seq, :provider, :model, 'SETTLED', 0, :actual, :actual, FALSE, 'UNRESERVED', :day, :month, :now, :now, :now)
                    ON CONFLICT (operation_id, attempt_seq) DO NOTHING
                    """, new MapSqlParameterSource().addValue("id", UUID.randomUUID()).addValue("op", c.operationId())
                    .addValue("seq", c.attemptSeq()).addValue("provider", c.provider()).addValue("model", c.model())
                    .addValue("actual", c.actualUsd()).addValue("day", c.day()).addValue("month", c.month()).addValue("now", ts(c.now())));
            if (inserted == 0) return CloseResult.noop();
            List<Crossing> crossings = new ArrayList<>();
            for (Key k : keys) {
                applySettle(k, BigDecimal.ZERO, c.actualUsd(), c.actualUsd(), false, c.now(), c.warnPercents(), crossings);
            }
            return new CloseResult(true, BigDecimal.ZERO, c.actualUsd(), crossings);
        });
        return r == null ? CloseResult.noop() : r;
    }

    private void applySettle(Key k, BigDecimal reserved, BigDecimal actual, BigDecimal overrun, boolean unknown,
                             Instant now, List<Integer> warn, List<Crossing> crossings) {
        MapSqlParameterSource p = keyParams(k, now).addValue("reserved", reserved).addValue("actual", actual)
                .addValue("overrun", overrun).addValue("unknown", unknown ? 1 : 0);
        List<BigDecimal[]> res = jdbc.query(SETTLE_ROW, p, (rs, i) ->
                new BigDecimal[]{rs.getBigDecimal("reserved_usd"), rs.getBigDecimal("settled_usd"),
                        BigDecimal.valueOf(rs.getInt("warn_level"))});
        if (!res.isEmpty()) raise(k, res.get(0), warn, now, crossings);
    }

    // ------------------------------------------------------------------ recovery / visibility

    @Override
    public List<OpenReservation> findExpired(Instant now, int limit) {
        return jdbc.query("""
                SELECT id, operation_id, attempt_seq, provider, model, reserved_usd FROM ai_spend_reservation
                WHERE status = 'RESERVED' AND expires_at < :now ORDER BY expires_at LIMIT :limit
                """, new MapSqlParameterSource("now", ts(now)).addValue("limit", limit),
                (rs, i) -> new OpenReservation(rs.getObject("id", UUID.class), rs.getObject("operation_id", UUID.class),
                        rs.getInt("attempt_seq"), rs.getString("provider"), rs.getString("model"), rs.getBigDecimal("reserved_usd")));
    }

    @Override
    public void recordDenial(String scope, PeriodType type, LocalDate periodStart, Instant now) {
        tx.executeWithoutResult(status -> jdbc.update("""
                INSERT INTO ai_spend_period (scope, period_type, period_start, reserved_usd, settled_usd, overrun_usd,
                                             unknown_cost_count, denied_count, warn_level, updated_at)
                VALUES (:scope, :type, :start, 0, 0, 0, 0, 1, 0, :now)
                ON CONFLICT (scope, period_type, period_start)
                DO UPDATE SET denied_count = ai_spend_period.denied_count + 1, updated_at = :now
                """, new MapSqlParameterSource().addValue("scope", scope).addValue("type", type.name())
                .addValue("start", periodStart).addValue("now", ts(now))));
    }

    // ------------------------------------------------------------------ helpers

    private void ensureRow(Key k, Instant now) {
        jdbc.update(ENSURE_ROW, keyParams(k, now));
    }

    private static MapSqlParameterSource keyParams(Key k, Instant now) {
        return new MapSqlParameterSource().addValue("scope", k.scope()).addValue("type", k.type().name())
                .addValue("start", k.start()).addValue("now", ts(now));
    }

    /** Raises the stored alert level once; only the caller whose UPDATE changed the row reports the crossing. */
    private void raise(Key k, BigDecimal[] row, List<Integer> warn, Instant now, List<Crossing> crossings) {
        BigDecimal committed = row[0].add(row[1]);
        int level = SpendStore.levelFor(committed, k.ceiling(), warn);
        if (level <= row[2].intValue()) return;
        int n = jdbc.update(RAISE_LEVEL, keyParams(k, now).addValue("level", level));
        if (n == 1) crossings.add(new Crossing(k.scope(), k.type(), k.start(), level, committed, k.ceiling()));
    }

    private static Timestamp ts(Instant i) {
        return Timestamp.from(i);
    }
}
