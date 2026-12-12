package com.ft.forma.entity.faq;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One FAQ entry (Milestone 2C-4B). Plain text only: question and answer are stored and returned exactly as sent
 * (trimmed); the server never produces HTML. FKs, CHECKs and indexes exist only through
 * db/migrations/008_faq_and_redemption_codes.sql.
 */
@Entity
@Table(name = "faq_entry")
public class FaqEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "question", nullable = false, length = 300)
    private String question;

    @Column(name = "answer", nullable = false, length = 4000)
    private String answer;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 24)
    private FaqCategory category;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FaqEntry() {}

    public FaqEntry(String question, String answer, FaqCategory category, int displayOrder, boolean active,
                    UUID adminId, Instant now) {
        this.question = question;
        this.answer = answer;
        this.category = category;
        this.displayOrder = displayOrder;
        this.active = active;
        this.createdBy = adminId;
        this.updatedBy = adminId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(String question, String answer, FaqCategory category, int displayOrder, UUID adminId, Instant now) {
        this.question = question;
        this.answer = answer;
        this.category = category;
        this.displayOrder = displayOrder;
        this.updatedBy = adminId;
        this.updatedAt = now;
    }

    public void setActive(boolean active, UUID adminId, Instant now) {
        this.active = active;
        this.updatedBy = adminId;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public String getQuestion() { return question; }
    public String getAnswer() { return answer; }
    public FaqCategory getCategory() { return category; }
    public int getDisplayOrder() { return displayOrder; }
    public boolean isActive() { return active; }
    public UUID getCreatedBy() { return createdBy; }
    public UUID getUpdatedBy() { return updatedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
