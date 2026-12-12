package com.ft.forma.entity.common;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.util.UUID;

/**
 * How many food-photo analyses one user has used on one day (Milestone 2B). One row per user per
 * day, separate from {@link CoachUsage} so the text-chat quota is untouched. Kept in the database
 * so the limit survives restarts and works across several backend instances.
 */
@Entity
@Table(
        name = "image_usage",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_image_usage_user_day",
                columnNames = {"user_id", "usage_date"}))
public class ImageUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "usage_date", nullable = false)
    private LocalDate usageDate;

    @Column(name = "usage_count", nullable = false)
    private int usageCount;

    protected ImageUsage() {}

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public LocalDate getUsageDate() { return usageDate; }
    public int getUsageCount() { return usageCount; }
}
