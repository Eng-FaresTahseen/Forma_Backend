package com.ft.forma.entity.support;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Append-only support history (creation, status changes, assignment). Support-specific; not SubscriptionAudit. */
@Entity
@Table(name = "support_event")
public class SupportEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private UUID actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, updatable = false, length = 20)
    private SupportEventType eventType;

    /** Previous / new value as text: a status name or an admin user id. */
    @Column(name = "from_value", updatable = false, length = 40)
    private String fromValue;

    @Column(name = "to_value", updatable = false, length = 40)
    private String toValue;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupportEvent() {}

    public SupportEvent(UUID ticketId, UUID actorId, SupportEventType eventType, String fromValue, String toValue, Instant createdAt) {
        this.ticketId = ticketId;
        this.actorId = actorId;
        this.eventType = eventType;
        this.fromValue = fromValue;
        this.toValue = toValue;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTicketId() { return ticketId; }
    public UUID getActorId() { return actorId; }
    public SupportEventType getEventType() { return eventType; }
    public String getFromValue() { return fromValue; }
    public String getToValue() { return toValue; }
    public Instant getCreatedAt() { return createdAt; }
}
