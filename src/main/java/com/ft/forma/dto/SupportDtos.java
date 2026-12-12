package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ft.forma.entity.support.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Support ticket API shapes (Milestone 2C-4A). Plain text everywhere: clients must render subject/body/notes as text, not HTML.
 *
 * Request bodies carry no user id, role, plan, author side, status (except the ADMIN status route) or assignee
 * (except the ADMIN assignee route). Unknown JSON properties are ignored, so they cannot bind to anything.
 * User-facing views ({@link TicketView}, {@link MessageView}, {@link CreateTicketResponse}, {@link UnreadCountResponse})
 * have no assignee, no admin identity and no internal-note data by construction.
 */
public final class SupportDtos {
    private SupportDtos() {}

    public static final int SUBJECT_MAX = 120;
    public static final int MESSAGE_MAX = 4000;
    public static final int NOTE_MAX = 2000;

    // ------------------------------ requests ------------------------------

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateTicketRequest(
            @NotBlank(message = "subject is required.")
            @Size(max = SUBJECT_MAX, message = "Keep the subject under 120 characters.") String subject,
            @NotNull(message = "category is required.") SupportCategory category,
            @NotBlank(message = "firstMessage is required.")
            @Size(max = MESSAGE_MAX, message = "Keep the message under 4000 characters.") String firstMessage
    ) {}

    /** User and admin public reply. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SendMessageRequest(
            @NotBlank(message = "body is required.")
            @Size(max = MESSAGE_MAX, message = "Keep the message under 4000 characters.") String body
    ) {}

    /** ADMIN only. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AdminStatusRequest(@NotNull(message = "status is required.") SupportTicketStatus status) {}

    /** ADMIN only. assigneeId null = unassign. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AssignRequest(UUID assigneeId) {}

    /** ADMIN only. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NoteRequest(
            @NotBlank(message = "body is required.")
            @Size(max = NOTE_MAX, message = "Keep the note under 2000 characters.") String body
    ) {}

    // ------------------------------ user-facing views ------------------------------

    public record TicketView(
            String id, String subject, String category, String status,
            Instant createdAt, Instant updatedAt, Instant lastActivityAt, Instant closedAt, boolean hasUnread
    ) {
        public static TicketView from(SupportTicket t) {
            return new TicketView(t.getId().toString(), t.getSubject(), t.getCategory().name(), t.getStatus().name(),
                    t.getCreatedAt(), t.getUpdatedAt(), t.getLastActivityAt(), t.getClosedAt(), t.hasUnreadForUser());
        }
    }

    /** No author id: the user only needs to know which side wrote it. */
    public record MessageView(String id, String authorSide, String body, Instant createdAt) {
        public static MessageView from(SupportMessage m) {
            return new MessageView(m.getId().toString(), m.getAuthorSide().name(), m.getBody(), m.getCreatedAt());
        }
    }

    public record CreateTicketResponse(TicketView ticket, MessageView firstMessage) {}

    public record UnreadCountResponse(long unreadTickets, long unreadMessages) {}

    // ------------------------------ admin views ------------------------------

    /** Support-relevant identity only (never password hash, tokens, plan details or profile/health data). */
    public record Requester(String id, String publicId, String name, String email, Instant accountCreatedAt) {}

    public record AdminTicketView(
            String id, String subject, String category, String status,
            Instant createdAt, Instant updatedAt, Instant lastActivityAt, Instant closedAt,
            Instant lastUserMessageAt, Instant lastAdminMessageAt,
            String assignedAdminId, String assignedAdminName,
            boolean unreadByAdmin, boolean awaitingAdminResponse, Requester requester
    ) {}

    public record AdminMessageView(String id, String authorSide, String authorUserId, String body, Instant createdAt) {
        public static AdminMessageView from(SupportMessage m) {
            return new AdminMessageView(m.getId().toString(), m.getAuthorSide().name(),
                    m.getAuthorUserId().toString(), m.getBody(), m.getCreatedAt());
        }
    }

    public record EventView(String id, String eventType, String actorId, String fromValue, String toValue, Instant createdAt) {
        public static EventView from(SupportEvent e) {
            return new EventView(e.getId().toString(), e.getEventType().name(), e.getActorId().toString(),
                    e.getFromValue(), e.getToValue(), e.getCreatedAt());
        }
    }

    /** Latest 20 events, newest first. */
    public record AdminTicketDetail(AdminTicketView ticket, List<EventView> recentEvents) {}

    public record NoteView(String id, String authorAdminId, String body, Instant createdAt) {
        public static NoteView from(SupportInternalNote n) {
            return new NoteView(n.getId().toString(), n.getAuthorAdminId().toString(), n.getBody(), n.getCreatedAt());
        }
    }

    public record SummaryView(
            Instant generatedAt, long openTickets, long inProgressTickets, long resolvedTickets, long closedTickets,
            long activeTickets, long unassignedActiveTickets, long awaitingAdminResponse, long unreadByAdmin,
            long assignedToMe
    ) {}
}
