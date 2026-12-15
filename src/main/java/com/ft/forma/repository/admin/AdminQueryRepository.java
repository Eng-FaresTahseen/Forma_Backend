package com.ft.forma.repository.admin;

import com.ft.forma.dto.AdminAnalyticsDtos.*;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Read-only, database-side aggregates for the admin dashboard (Milestone 2C-3). Plain SQL with bound
 * parameters; the only text spliced into SQL comes from fixed whitelists in this class (column
 * expressions, sort keys, date_trunc units), never from request values.
 */
@Repository
public class AdminQueryRepository {

    /** A user row as the admin screens need it. Never includes password_hash. */
    public record UserRow(UUID id, String publicId, String name, String email, String role,
                          String subscriptionPlan, Instant subscriptionExpiresAt, Instant createdAt) {}

    /** All optional; userId is used for the per-user usage view. */
    public record AiFilter(Instant from, Instant toExclusive, UUID userId, String provider, String model,
                           String plan, String feature, String capability, Boolean success, String failureKind) {}

    /** Stored paid plan: PRO (or the legacy PREMIUM spelling, rows not yet migrated by 013) or the internal MAX tier. */
    private static final String PRO = "upper(subscription_plan) IN ('PRO','PREMIUM','MAX')";
    private static final String ACTIVE = "(" + PRO + " AND (subscription_expires_at IS NULL OR subscription_expires_at > :now))";
    private static final String EXPIRED = "(" + PRO + " AND subscription_expires_at IS NOT NULL AND subscription_expires_at <= :now)";

    private static final Map<String, String> AI_DIMENSIONS = Map.of(
            "provider", "provider", "plan", "plan", "feature", "feature", "capability", "capability",
            "failure_kind", "coalesce(failure_kind, 'NONE')");

    private static final Map<String, String> USER_SORTS = Map.of(
            "createdAt", "created_at", "name", "lower(name)", "email", "lower(email)",
            "subscriptionExpiresAt", "subscription_expires_at");

    private final NamedParameterJdbcTemplate jdbc;

    public AdminQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static OffsetDateTime odt(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    // ---------------- dashboard ----------------

    public UserCounts userCounts(Instant now, Instant from, Instant toExclusive) {
        String sql = "SELECT count(*) AS total,"
                + " count(*) FILTER (WHERE role = 'ADMIN') AS admins,"
                + " count(*) FILTER (WHERE " + ACTIVE + ") AS premium_active,"
                + " count(*) FILTER (WHERE " + PRO + " AND subscription_expires_at IS NULL) AS premium_no_expiry,"
                + " count(*) FILTER (WHERE " + EXPIRED + ") AS premium_expired,"
                + " count(*) FILTER (WHERE " + PRO + " AND subscription_expires_at > :now AND subscription_expires_at <= :soon) AS expiring_soon,"
                + " count(*) FILTER (WHERE created_at >= :from AND created_at < :to) AS in_range"
                + " FROM users";
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("now", odt(now)).addValue("soon", odt(now.plusSeconds(7L * 86400)))
                .addValue("from", odt(from)).addValue("to", odt(toExclusive));
        return jdbc.queryForObject(sql, p, (rs, i) -> {
            long total = rs.getLong("total");
            long active = rs.getLong("premium_active");
            return new UserCounts(total, total - active, active, rs.getLong("premium_expired"),
                    rs.getLong("premium_no_expiry"), rs.getLong("expiring_soon"),
                    rs.getLong("admins"), rs.getLong("in_range"));
        });
    }

    public AiCounts aiCounts(AiFilter f) {
        Where w = aiWhere(f);
        String sql = "SELECT count(*) AS attempts,"
                + " count(*) FILTER (WHERE success) AS ok,"
                + " count(*) FILTER (WHERE NOT success) AS failed,"
                + " count(*) FILTER (WHERE capability = 'TEXT') AS text_n,"
                + " count(*) FILTER (WHERE capability = 'VISION') AS vision_n,"
                + " count(*) FILTER (WHERE failure_kind = 'RATE_LIMITED') AS rate_limited,"
                + " count(DISTINCT user_id) AS users"
                + " FROM ai_usage_event" + w.sql;
        return jdbc.queryForObject(sql, w.params, (rs, i) -> new AiCounts(
                rs.getLong("attempts"), rs.getLong("ok"), rs.getLong("failed"), rs.getLong("text_n"),
                rs.getLong("vision_n"), rs.getLong("rate_limited"), rs.getLong("users")));
    }

    /** Sum of daily quota counters. usage_date is in coach.quota-timezone (default UTC). */
    public QuotaUsage coachMessages(UUID userId, LocalDate from, LocalDate to) {
        return quota("coach_usage", "message_count", userId, from, to);
    }

    public QuotaUsage foodImageAnalyses(UUID userId, LocalDate from, LocalDate to) {
        return quota("image_usage", "usage_count", userId, from, to);
    }

    private QuotaUsage quota(String table, String column, UUID userId, LocalDate from, LocalDate to) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("a", from).addValue("b", to);
        String user = "";
        if (userId != null) {
            user = " AND user_id = :uid";
            p.addValue("uid", userId);
        }
        // table/column are constants of this class, never request input.
        String sql = "SELECT coalesce(sum(" + column + "), 0) AS used, count(DISTINCT user_id) AS users FROM "
                + table + " WHERE usage_date >= :a AND usage_date <= :b" + user;
        return jdbc.queryForObject(sql, p, (rs, i) -> new QuotaUsage(rs.getLong("used"), rs.getLong("users")));
    }

    public long pendingSubscriptionRequests() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM subscription_request WHERE status = 'PENDING'",
                new MapSqlParameterSource(), Long.class);
        return n == null ? 0 : n;
    }

    // ---------------- AI analytics ----------------

    public AiStatRow aiTotals(AiFilter f) {
        Where w = aiWhere(f);
        return jdbc.queryForObject("SELECT NULL AS k, NULL AS k2, " + STAT_COLUMNS + " FROM ai_usage_event" + w.sql,
                w.params, STAT_MAPPER);
    }

    /** dim: provider | plan | feature | capability | failure_kind (whitelisted). */
    public List<AiStatRow> aiGrouped(AiFilter f, String dim) {
        String expr = AI_DIMENSIONS.get(dim);
        if (expr == null) throw new IllegalArgumentException("unknown dimension");
        Where w = aiWhere(f);
        return jdbc.query("SELECT " + expr + " AS k, NULL AS k2, " + STAT_COLUMNS + " FROM ai_usage_event" + w.sql
                + " GROUP BY k ORDER BY count(*) DESC, k LIMIT 100", w.params, STAT_MAPPER);
    }

    public List<AiStatRow> aiByModel(AiFilter f) {
        Where w = aiWhere(f);
        return jdbc.query("SELECT provider AS k, model AS k2, " + STAT_COLUMNS + " FROM ai_usage_event" + w.sql
                + " GROUP BY provider, model ORDER BY count(*) DESC, provider, model LIMIT 100", w.params, STAT_MAPPER);
    }

    public List<AiStatRow> aiDaily(AiFilter f) {
        Where w = aiWhere(f);
        return jdbc.query("SELECT to_char(date_trunc('day', created_at AT TIME ZONE 'UTC'), 'YYYY-MM-DD') AS k, NULL AS k2, "
                + STAT_COLUMNS + " FROM ai_usage_event" + w.sql + " GROUP BY k ORDER BY k", w.params, STAT_MAPPER);
    }

    private static final String STAT_COLUMNS =
            "count(*) AS attempts,"
                    + " count(*) FILTER (WHERE success) AS ok,"
                    + " count(*) FILTER (WHERE NOT success) AS failed,"
                    + " coalesce(sum(input_tokens), 0) AS in_tok,"
                    + " coalesce(sum(output_tokens), 0) AS out_tok,"
                    + " avg(latency_ms) AS avg_lat,"
                    + " avg(latency_ms) FILTER (WHERE success) AS avg_ok_lat";

    private static final RowMapper<AiStatRow> STAT_MAPPER = (rs, i) -> new AiStatRow(
            rs.getString("k"), rs.getString("k2"), rs.getLong("attempts"), rs.getLong("ok"), rs.getLong("failed"),
            rs.getLong("in_tok"), rs.getLong("out_tok"), avg(rs, "avg_lat"), avg(rs, "avg_ok_lat"));

    private static Double avg(ResultSet rs, String col) throws SQLException {
        double d = rs.getDouble(col);
        if (rs.wasNull()) return null;
        return Math.round(d * 10.0) / 10.0;
    }

    private record Where(String sql, MapSqlParameterSource params) {}

    private Where aiWhere(AiFilter f) {
        StringBuilder sb = new StringBuilder(" WHERE created_at >= :from AND created_at < :to");
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("from", odt(f.from())).addValue("to", odt(f.toExclusive()));
        eq(sb, p, "user_id", "uid", f.userId());
        eq(sb, p, "provider", "provider", f.provider());
        eq(sb, p, "model", "model", f.model());
        if ("PRO".equals(f.plan())) {
            sb.append(" AND plan IN ('PRO','PREMIUM')"); // usage rows written before 3C-1 say PREMIUM
        } else {
            eq(sb, p, "plan", "plan", f.plan());
        }
        eq(sb, p, "feature", "feature", f.feature());
        eq(sb, p, "capability", "capability", f.capability());
        eq(sb, p, "failure_kind", "failureKind", f.failureKind());
        if (f.success() != null) {
            sb.append(" AND success = :success");
            p.addValue("success", f.success());
        }
        return new Where(sb.toString(), p);
    }

    private static void eq(StringBuilder sb, MapSqlParameterSource p, String column, String name, Object value) {
        if (value == null) return;
        sb.append(" AND ").append(column).append(" = :").append(name);
        p.addValue(name, value);
    }

    // ---------------- registrations ----------------

    /** unit: day | week | month (whitelisted by the caller AND re-checked here). Buckets are UTC. */
    public List<RegistrationPoint> registrations(String unit, Instant from, Instant toExclusive) {
        if (!Set.of("day", "week", "month").contains(unit)) throw new IllegalArgumentException("unit");
        String sql = "SELECT to_char(date_trunc('" + unit + "', created_at AT TIME ZONE 'UTC'), 'YYYY-MM-DD') AS b,"
                + " count(*) AS n FROM users WHERE created_at >= :from AND created_at < :to GROUP BY b ORDER BY b";
        return jdbc.query(sql, new MapSqlParameterSource().addValue("from", odt(from)).addValue("to", odt(toExclusive)),
                (rs, i) -> new RegistrationPoint(rs.getString("b"), rs.getLong("n")));
    }

    // ---------------- users ----------------

    public record UserFilter(String q, String plan, String subscription, String role,
                             Instant registeredFrom, Instant registeredToExclusive) {}

    private static final String USER_COLUMNS =
            "id, public_id, name, email, role, subscription_plan, subscription_expires_at, created_at";

    private static final RowMapper<UserRow> USER_MAPPER = (rs, i) -> new UserRow(
            rs.getObject("id", UUID.class), rs.getString("public_id"), rs.getString("name"), rs.getString("email"),
            rs.getString("role"), rs.getString("subscription_plan"),
            instant(rs, "subscription_expires_at"), instant(rs, "created_at"));

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    public record UserPageResult(List<UserRow> rows, long total) {}

    public UserPageResult users(UserFilter f, Instant now, String sortKey, boolean asc, int page, int size) {
        String sortExpr = USER_SORTS.get(sortKey);
        if (sortExpr == null) throw new IllegalArgumentException("sort");
        StringBuilder w = new StringBuilder(" WHERE 1=1");
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("now", odt(now));
        if (f.q() != null) {
            w.append(" AND (lower(email) LIKE :q ESCAPE '\\' OR lower(name) LIKE :q ESCAPE '\\' OR lower(public_id) LIKE :q ESCAPE '\\')");
            p.addValue("q", "%" + escapeLike(f.q().toLowerCase(Locale.ROOT)) + "%");
        }
        if ("PRO".equals(f.plan())) {
            w.append(" AND ").append(ACTIVE).append(" AND upper(subscription_plan) IN ('PRO','PREMIUM')");
        } else if ("MAX".equals(f.plan())) {
            w.append(" AND ").append(ACTIVE).append(" AND upper(subscription_plan) = 'MAX'");
        } else if ("ACTIVE".equals(f.subscription())) {
            w.append(" AND ").append(ACTIVE);
        }
        if ("FREE".equals(f.plan())) w.append(" AND NOT coalesce(").append(ACTIVE).append(", false)");
        if ("EXPIRED".equals(f.subscription())) w.append(" AND ").append(EXPIRED);
        if ("NONE".equals(f.subscription())) w.append(" AND NOT coalesce(").append(PRO).append(", false)");
        if (f.role() != null) {
            w.append(" AND role = :role");
            p.addValue("role", f.role());
        }
        if (f.registeredFrom() != null) {
            w.append(" AND created_at >= :rf");
            p.addValue("rf", odt(f.registeredFrom()));
        }
        if (f.registeredToExclusive() != null) {
            w.append(" AND created_at < :rt");
            p.addValue("rt", odt(f.registeredToExclusive()));
        }
        Long total = jdbc.queryForObject("SELECT count(*) FROM users" + w, p, Long.class);
        String dir = asc ? "ASC" : "DESC";
        String nulls = "subscriptionExpiresAt".equals(sortKey) ? " NULLS LAST" : "";
        p.addValue("lim", size).addValue("off", (long) page * size);
        List<UserRow> rows = jdbc.query("SELECT " + USER_COLUMNS + " FROM users" + w
                + " ORDER BY " + sortExpr + " " + dir + nulls + ", id " + dir + " LIMIT :lim OFFSET :off", p, USER_MAPPER);
        return new UserPageResult(rows, total == null ? 0 : total);
    }

    public Optional<UserRow> user(UUID id) {
        return jdbc.query("SELECT " + USER_COLUMNS + " FROM users WHERE id = :id",
                new MapSqlParameterSource("id", id), USER_MAPPER).stream().findFirst();
    }

    /** One query for a page of requesters (avoids loading User entities and their eager relations). */
    public Map<UUID, UserRow> users(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<UUID, UserRow> out = new HashMap<>();
        jdbc.query("SELECT " + USER_COLUMNS + " FROM users WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", ids), USER_MAPPER).forEach(r -> out.put(r.id(), r));
        return out;
    }

    /** 3C-3D: ids of users whose email, name or public id contains {@code q} (case-insensitive, LIKE wildcards escaped), at most {@code limit}. */
    public List<UUID> userIdsMatching(String q, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("q", "%" + escapeLike(q.toLowerCase(Locale.ROOT)) + "%").addValue("lim", limit);
        return jdbc.query("SELECT id FROM users WHERE lower(email) LIKE :q ESCAPE '\\' OR lower(name) LIKE :q ESCAPE '\\' "
                + "OR lower(public_id) LIKE :q ESCAPE '\\' ORDER BY id LIMIT :lim", p, (rs, i) -> rs.getObject("id", UUID.class));
    }

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
