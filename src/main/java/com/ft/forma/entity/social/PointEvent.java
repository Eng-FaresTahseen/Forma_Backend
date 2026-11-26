package com.ft.forma.entity.social;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Points earned by a user. sourceId is UNIQUE so the same workout can never
 * award points twice (for example "workout:<sessionId>").
 */
@Entity
@Table(
        name = "point_events",
        uniqueConstraints = @UniqueConstraint(name = "uk_point_event_source", columnNames = {"source_id"})
)
public class PointEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false)
    private int points;

    @Column(name = "source_id", nullable = false, length = 100)
    private String sourceId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected PointEvent() {}

    public PointEvent(User user, int points, String sourceId) {
        this.user = user;
        this.points = points;
        this.sourceId = sourceId;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public User getUser() { return user; }
    public int getPoints() { return points; }
    public String getSourceId() { return sourceId; }
    public Instant getCreatedAt() { return createdAt; }
}
