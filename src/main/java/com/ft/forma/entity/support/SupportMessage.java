package com.ft.forma.entity.support;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One PUBLIC message of a ticket thread. Append-only (no setters, no update/delete path).
 * authorUserId has no foreign key on purpose: the message history must survive deleting an admin account.
 * Internal admin notes are a different table/entity ({@link SupportInternalNote}).
 */
@Entity
@Table(name = "support_message")
public class SupportMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Column(name = "author_user_id", nullable = false, updatable = false)
    private UUID authorUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "author_side", nullable = false, updatable = false, length = 8)
    private SupportAuthorSide authorSide;

    @Column(name = "body", nullable = false, updatable = false, length = 4000)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupportMessage() {}

    public SupportMessage(UUID ticketId, UUID authorUserId, SupportAuthorSide authorSide, String body, Instant createdAt) {
        this.ticketId = ticketId;
        this.authorUserId = authorUserId;
        this.authorSide = authorSide;
        this.body = body;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTicketId() { return ticketId; }
    public UUID getAuthorUserId() { return authorUserId; }
    public SupportAuthorSide getAuthorSide() { return authorSide; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
}
