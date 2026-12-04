package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.util.UUID;

/**
 * How many coach messages one user has used on one day. One row per user per day.
 * Kept in the database (not in memory) so the limit survives restarts and works
 * when the backend runs on more than one instance.
 */
@Entity
@Table(
        name = "coach_usage",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_coach_usage_user_day",
                columnNames = {"user_id", "usage_date"}))
public class CoachUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "usage_date", nullable = false)
    private LocalDate usageDate;

    @Column(name = "message_count", nullable = false)
    private int messageCount;

    protected CoachUsage() {}

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public LocalDate getUsageDate() { return usageDate; }
    public int getMessageCount() { return messageCount; }
}
