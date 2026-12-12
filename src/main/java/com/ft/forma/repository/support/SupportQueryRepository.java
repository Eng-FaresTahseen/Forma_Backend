package com.ft.forma.repository.support;

import com.ft.forma.entity.support.SupportCategory;
import com.ft.forma.entity.support.SupportTicketStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.ft.forma.repository.admin.AdminQueryRepository.odt;

/**
 * Read-only aggregates and the filtered admin list (Milestone 2C-4A). Every request value is a bound parameter;
 * the only SQL text spliced together is fixed in this class. Counts are computed by the database.
 * The definitions below MUST stay equal to SupportTicket.hasUnreadForUser / hasUnreadForAdmin / isAwaitingAdminResponse.
 */
@Repository
public class SupportQueryRepository {

    /** All optional. {@code assigned}: true = has an assignee, false = unassigned. */
    public record AdminTicketFilter(SupportTicketStatus status, SupportCategory category, UUID requesterId,
                                    Instant createdFrom, Instant createdToExclusive, Boolean unreadByAdmin,
                                    Boolean awaitingAdmin, Boolean assigned, UUID assigneeId) {}

    public record IdPage(List<UUID> ids, long total) {}

    public record UserUnread(long unreadTickets, long unreadMessages) {}

    public record Summary(long open, long inProgress, long resolved, long closed, long active,
                          long unassignedActive, long awaitingAdminResponse, long unreadByAdmin, long assignedToMe) {}

    static final String UNREAD_BY_ADMIN =
            "(last_user_message_at IS NOT NULL AND (admin_last_read_at IS NULL OR last_user_message_at > admin_last_read_at))";
    static final String AWAITING_ADMIN =
            "(status <> 'CLOSED' AND last_user_message_at IS NOT NULL"
                    + " AND (last_admin_message_at IS NULL OR last_user_message_at > last_admin_message_at))";

    private final NamedParameterJdbcTemplate jdbc;

    public SupportQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** WHERE clause made only of fixed fragments and :placeholders; values go into {@code p}. */
    static String where(AdminTicketFilter f, MapSqlParameterSource p) {
        List<String> parts = new ArrayList<>();
        if (f.status() != null) { parts.add("status = :status"); p.addValue("status", f.status().name()); }
        if (f.category() != null) { parts.add("category = :category"); p.addValue("category", f.category().name()); }
        if (f.requesterId() != null) { parts.add("user_id = :requesterId"); p.addValue("requesterId", f.requesterId()); }
        if (f.createdFrom() != null) { parts.add("created_at >= :createdFrom"); p.addValue("createdFrom", odt(f.createdFrom())); }
        if (f.createdToExclusive() != null) { parts.add("created_at < :createdTo"); p.addValue("createdTo", odt(f.createdToExclusive())); }
        if (f.unreadByAdmin() != null) { parts.add(f.unreadByAdmin() ? UNREAD_BY_ADMIN : "NOT " + UNREAD_BY_ADMIN); }
        if (f.awaitingAdmin() != null) { parts.add(f.awaitingAdmin() ? AWAITING_ADMIN : "NOT " + AWAITING_ADMIN); }
        if (f.assigned() != null) { parts.add(f.assigned() ? "assigned_admin_id IS NOT NULL" : "assigned_admin_id IS NULL"); }
        if (f.assigneeId() != null) { parts.add("assigned_admin_id = :assigneeId"); p.addValue("assigneeId", f.assigneeId()); }
        return parts.isEmpty() ? "" : " WHERE " + String.join(" AND ", parts);
    }

    /** One page of ticket ids, newest activity first, id as the unique tie-breaker (stable paging). */
    public IdPage adminTicketIds(AdminTicketFilter f, int page, int size) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        String where = where(f, p);
        Long total = jdbc.queryForObject("SELECT count(*) FROM support_ticket" + where, p, Long.class);
        p.addValue("limit", size);
        p.addValue("offset", (long) page * size);
        List<UUID> ids = jdbc.query("SELECT id FROM support_ticket" + where
                        + " ORDER BY last_activity_at DESC, id DESC LIMIT :limit OFFSET :offset", p,
                (rs, i) -> rs.getObject("id", UUID.class));
        return new IdPage(ids, total == null ? 0 : total);
    }

    /** Unread tickets and unread PUBLIC admin messages of one user. Internal notes live elsewhere and are not counted. */
    public UserUnread userUnread(UUID userId) {
        String sql = "SELECT"
                + " (SELECT count(*) FROM support_ticket t WHERE t.user_id = :u AND t.last_admin_message_at IS NOT NULL"
                + "    AND (t.user_last_read_at IS NULL OR t.last_admin_message_at > t.user_last_read_at)) AS unread_tickets,"
                + " (SELECT count(*) FROM support_message m JOIN support_ticket t ON t.id = m.ticket_id"
                + "    WHERE t.user_id = :u AND m.author_side = 'ADMIN'"
                + "    AND (t.user_last_read_at IS NULL OR m.created_at > t.user_last_read_at)) AS unread_messages";
        return jdbc.queryForObject(sql, new MapSqlParameterSource("u", userId),
                (rs, i) -> new UserUnread(rs.getLong("unread_tickets"), rs.getLong("unread_messages")));
    }

    /** Support summary computed in one aggregate query. */
    public Summary summary(UUID adminId) {
        String sql = "SELECT"
                + " count(*) FILTER (WHERE status = 'OPEN') AS open_c,"
                + " count(*) FILTER (WHERE status = 'IN_PROGRESS') AS in_progress_c,"
                + " count(*) FILTER (WHERE status = 'RESOLVED') AS resolved_c,"
                + " count(*) FILTER (WHERE status = 'CLOSED') AS closed_c,"
                + " count(*) FILTER (WHERE status <> 'CLOSED') AS active_c,"
                + " count(*) FILTER (WHERE status <> 'CLOSED' AND assigned_admin_id IS NULL) AS unassigned_c,"
                + " count(*) FILTER (WHERE " + AWAITING_ADMIN + ") AS awaiting_c,"
                + " count(*) FILTER (WHERE " + UNREAD_BY_ADMIN + ") AS unread_c,"
                + " count(*) FILTER (WHERE status <> 'CLOSED' AND assigned_admin_id = :admin) AS mine_c"
                + " FROM support_ticket";
        return jdbc.queryForObject(sql, new MapSqlParameterSource("admin", adminId),
                (rs, i) -> new Summary(rs.getLong("open_c"), rs.getLong("in_progress_c"), rs.getLong("resolved_c"),
                        rs.getLong("closed_c"), rs.getLong("active_c"), rs.getLong("unassigned_c"),
                        rs.getLong("awaiting_c"), rs.getLong("unread_c"), rs.getLong("mine_c")));
    }
}
