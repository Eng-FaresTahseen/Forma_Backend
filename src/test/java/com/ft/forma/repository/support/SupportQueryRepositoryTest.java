package com.ft.forma.repository.support;

import com.ft.forma.entity.support.SupportCategory;
import com.ft.forma.entity.support.SupportTicketStatus;
import com.ft.forma.repository.support.SupportQueryRepository.AdminTicketFilter;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The WHERE builder only: fixed fragments + bound parameters (the SQL itself is a local-checklist item). */
class SupportQueryRepositoryTest {

    private static AdminTicketFilter none() {
        return new AdminTicketFilter(null, null, null, null, null, null, null, null, null);
    }

    @Test
    void noFilterMeansNoWhere() {
        assertEquals("", SupportQueryRepository.where(none(), new MapSqlParameterSource()));
    }

    @Test
    void everyValueIsABoundParameterNeverSplicedIntoTheSql() {
        UUID requester = UUID.randomUUID();
        UUID assignee = UUID.randomUUID();
        var f = new AdminTicketFilter(SupportTicketStatus.OPEN, SupportCategory.BUG_REPORT, requester,
                Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-10T00:00:00Z"), true, true, true, assignee);
        MapSqlParameterSource p = new MapSqlParameterSource();
        String sql = SupportQueryRepository.where(f, p);

        assertTrue(sql.startsWith(" WHERE "));
        for (String ph : new String[]{":status", ":category", ":requesterId", ":createdFrom", ":createdTo", ":assigneeId"}) {
            assertTrue(sql.contains(ph), ph);
        }
        assertFalse(sql.contains(requester.toString()));
        assertFalse(sql.contains(assignee.toString()));
        assertFalse(sql.contains("BUG_REPORT"));
        assertEquals("OPEN", p.getValue("status"));
        assertEquals("BUG_REPORT", p.getValue("category"));
        assertEquals(requester, p.getValue("requesterId"));
        assertEquals(assignee, p.getValue("assigneeId"));
    }

    @Test
    void booleanFiltersCanSelectEitherSide() {
        MapSqlParameterSource p = new MapSqlParameterSource();
        String unread = SupportQueryRepository.where(
                new AdminTicketFilter(null, null, null, null, null, true, null, null, null), p);
        String read = SupportQueryRepository.where(
                new AdminTicketFilter(null, null, null, null, null, false, null, null, null), p);
        assertTrue(unread.contains(SupportQueryRepository.UNREAD_BY_ADMIN));
        assertTrue(read.contains("NOT " + SupportQueryRepository.UNREAD_BY_ADMIN));

        String unassigned = SupportQueryRepository.where(
                new AdminTicketFilter(null, null, null, null, null, null, null, false, null), p);
        assertTrue(unassigned.contains("assigned_admin_id IS NULL"));
    }

    @Test
    void awaitingDefinitionExcludesClosedTickets() {
        assertTrue(SupportQueryRepository.AWAITING_ADMIN.contains("status <> 'CLOSED'"));
        assertTrue(SupportQueryRepository.AWAITING_ADMIN.contains("last_user_message_at > last_admin_message_at"));
    }
}
