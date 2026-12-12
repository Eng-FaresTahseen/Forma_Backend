package com.ft.forma.entity.support;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * A support ticket. The thread lives in {@link SupportMessage} (the first message is a normal public message).
 * Plain UUID columns, no JPA relations. Indexes, CHECKs and foreign keys exist only through
 * db/migrations/007_support_tickets.sql (Hibernate ddl-auto=update creates the bare tables).
 *
 * Read tracking (per side, timestamps on the ticket):
 *  - lastUserMessageAt / lastAdminMessageAt: newest PUBLIC message of that side (internal notes never touch them).
 *  - userLastReadAt / adminLastReadAt: when that side last read the thread (explicit mark-read or own message).
 *  - the user has unread  iff lastAdminMessageAt > userLastReadAt (or never read)
 *  - the admin side has unread iff lastUserMessageAt > adminLastReadAt (shared inbox: one marker for all admins).
 */
@Entity
@Table(name = "support_ticket")
public class SupportTicket {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "subject", nullable = false, length = 120)
    private String subject;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 24)
    private SupportCategory category;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private SupportTicketStatus status = SupportTicketStatus.OPEN;

    @Column(name = "assigned_admin_id")
    private UUID assignedAdminId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Moves on messages, status changes and assignment; NOT on read markers (reading must not reorder lists). */
    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "last_user_message_at")
    private Instant lastUserMessageAt;

    @Column(name = "last_admin_message_at")
    private Instant lastAdminMessageAt;

    @Column(name = "user_last_read_at")
    private Instant userLastReadAt;

    @Column(name = "admin_last_read_at")
    private Instant adminLastReadAt;

    protected SupportTicket() {}

    public SupportTicket(UUID userId, String subject, SupportCategory category, Instant now) {
        this.userId = userId;
        this.subject = subject;
        this.category = category;
        this.createdAt = now;
        this.updatedAt = now;
        this.lastActivityAt = now;
    }

    // ---- public message bookkeeping (call under the ticket row lock) ----

    public void recordUserMessage(Instant now) {
        lastUserMessageAt = latest(lastUserMessageAt, now);
        userLastReadAt = latest(userLastReadAt, now); // the author has read their own message
        touch(now);
    }

    public void recordAdminMessage(Instant now) {
        lastAdminMessageAt = latest(lastAdminMessageAt, now);
        adminLastReadAt = latest(adminLastReadAt, now);
        touch(now);
    }

    /** Never earlier than the newest admin message, so clock skew between instances cannot leave a read message unread. */
    public void markReadByUser(Instant now) {
        userLastReadAt = latest(latest(userLastReadAt, now), lastAdminMessageAt);
        updatedAt = latest(updatedAt, now);
    }

    public void markReadByAdmin(Instant now) {
        adminLastReadAt = latest(latest(adminLastReadAt, now), lastUserMessageAt);
        updatedAt = latest(updatedAt, now);
    }

    // ---- status / assignment ----

    public void changeStatus(SupportTicketStatus to, Instant now) {
        this.status = to;
        this.closedAt = to == SupportTicketStatus.CLOSED ? now : null;
        touch(now);
    }

    public void assignTo(UUID adminId, Instant now) {
        this.assignedAdminId = adminId;
        touch(now);
    }

    private void touch(Instant now) {
        updatedAt = latest(updatedAt, now);
        lastActivityAt = latest(lastActivityAt, now);
    }

    private static Instant latest(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return b.isAfter(a) ? b : a;
    }

    // ---- derived state (same definitions as the SQL in SupportQueryRepository) ----

    public boolean hasUnreadForUser() {
        return lastAdminMessageAt != null && (userLastReadAt == null || lastAdminMessageAt.isAfter(userLastReadAt));
    }

    public boolean hasUnreadForAdmin() {
        return lastUserMessageAt != null && (adminLastReadAt == null || lastUserMessageAt.isAfter(adminLastReadAt));
    }

    /** Active ticket whose newest public message is from the user (or no admin reply yet). */
    public boolean isAwaitingAdminResponse() {
        return status.isActive() && lastUserMessageAt != null
                && (lastAdminMessageAt == null || lastUserMessageAt.isAfter(lastAdminMessageAt));
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getSubject() { return subject; }
    public SupportCategory getCategory() { return category; }
    public SupportTicketStatus getStatus() { return status; }
    public UUID getAssignedAdminId() { return assignedAdminId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getLastActivityAt() { return lastActivityAt; }
    public Instant getClosedAt() { return closedAt; }
    public Instant getLastUserMessageAt() { return lastUserMessageAt; }
    public Instant getLastAdminMessageAt() { return lastAdminMessageAt; }
    public Instant getUserLastReadAt() { return userLastReadAt; }
    public Instant getAdminLastReadAt() { return adminLastReadAt; }
}
