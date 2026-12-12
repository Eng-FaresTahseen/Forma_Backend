package com.ft.forma.ai.scheduler;

import com.ft.forma.entity.identity.UserPlan;

import java.time.Duration;
import java.util.UUID;

/**
 * The shared (PostgreSQL) side of the scheduler. Every method is ONE short transaction; none of
 * them is ever open while a provider is being called. This interface is the test seam: production
 * uses {@link PostgresTicketStore}, tests use an in-memory fake.
 *
 * A ticket is a coordination record. Only the instance that created it (ownerInstance) ever
 * executes its work, because the prompt exists only in that instance's memory. Any instance may
 * GRANT a slot to any ticket (that is just a state change); the owner notices on its next poll.
 */
public interface TicketStore {

    record NewTicket(UUID userId, UserPlan plan, String feature, String capability,
                     int boostSeconds, Duration maxWait, String ownerInstance) {}

    enum Admission { ACCEPTED, QUEUE_FULL, USER_LIMIT }

    /** {@code status} is only meaningful when ACCEPTED (QUEUED, or GRANTED when a slot was free at once). */
    record Enqueued(Admission admission, UUID ticketId, AiJobStatus status) {}

    /** Atomic admission (user limit, queue depth, Free share), insert, and an immediate dispatch attempt. */
    Enqueued enqueue(NewTicket ticket);

    /** Tries to dispatch free slots, then returns the ticket's current status (null if it no longer exists). */
    AiJobStatus poll(UUID ticketId);

    /** GRANTED -> RUNNING and extends the lease; false when the grant was lost (lease lapsed, already ended). */
    boolean start(UUID ticketId);

    /** QUEUED/GRANTED -> a terminal state (CANCELLED or TIMED_OUT); false when it is no longer abandonable. */
    boolean abandon(UUID ticketId, AiJobStatus terminal, String outcome);

    /** GRANTED/RUNNING -> COMPLETED or FAILED and frees the slot; a no-op when already ended (e.g. EXPIRED). */
    void finish(UUID ticketId, AiJobStatus terminal, String outcome);

    /** Deletes finished tickets older than the retention. Returns how many were removed. */
    int cleanup();
}
