package com.ft.forma.entity.support;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Private admin note on a ticket. Separate table and entity on purpose: no user-facing query, repository method or
 * DTO references this class, so a note cannot leak through the public thread. Append-only. Never affects unread state.
 */
@Entity
@Table(name = "support_internal_note")
public class SupportInternalNote {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Column(name = "author_admin_id", nullable = false, updatable = false)
    private UUID authorAdminId;

    @Column(name = "body", nullable = false, updatable = false, length = 2000)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupportInternalNote() {}

    public SupportInternalNote(UUID ticketId, UUID authorAdminId, String body, Instant createdAt) {
        this.ticketId = ticketId;
        this.authorAdminId = authorAdminId;
        this.body = body;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTicketId() { return ticketId; }
    public UUID getAuthorAdminId() { return authorAdminId; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
}
