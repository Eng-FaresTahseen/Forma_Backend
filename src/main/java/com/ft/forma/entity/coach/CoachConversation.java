package com.ft.forma.entity.coach;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * One persisted AI-coach conversation. It belongs to exactly one user (plain user_id column,
 * no foreign key, like the other AI tables). Messages live in {@link CoachMessage}.
 *
 * lastSeq is the sequence number of the newest message (messages are numbered 1, 2, 3...).
 * summary covers every message with seq <= summaryThroughSeq: it is conversational memory only,
 * never a source of truth for workouts, nutrition or progress.
 * The table is created by Hibernate (ddl-auto=update); the SQL is db/migrations/002_coach_conversations.sql.
 */
@Entity
@Table(
        name = "coach_conversation",
        indexes = @Index(name = "idx_coach_conv_user_updated", columnList = "user_id, archived, updated_at"))
public class CoachConversation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "title", length = 120)
    private String title;

    @Column(name = "archived", nullable = false)
    private boolean archived;

    @Column(name = "summary", columnDefinition = "text")
    private String summary;

    @Column(name = "summary_through_seq", nullable = false)
    private long summaryThroughSeq;

    @Column(name = "last_seq", nullable = false)
    private long lastSeq;

    @Column(name = "message_count", nullable = false)
    private int messageCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CoachConversation() {}

    public CoachConversation(UUID userId, String title, Instant now) {
        this.userId = userId;
        this.title = title;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getTitle() { return title; }
    public boolean isArchived() { return archived; }
    public String getSummary() { return summary; }
    public long getSummaryThroughSeq() { return summaryThroughSeq; }
    public long getLastSeq() { return lastSeq; }
    public int getMessageCount() { return messageCount; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void setTitle(String title) { this.title = title; }
    public void setArchived(boolean archived) { this.archived = archived; }
    public void setLastSeq(long lastSeq) { this.lastSeq = lastSeq; }
    public void setMessageCount(int messageCount) { this.messageCount = messageCount; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
