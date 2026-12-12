package com.ft.forma.ai.scheduler;

import java.util.List;

/**
 * Life cycle of one scheduling ticket (table ai_job).
 *
 * QUEUED   waiting for a global slot
 * GRANTED  a slot is reserved for it (short grant lease); only the owning instance may start it
 * RUNNING  the owning instance is calling the AI router (longer execution lease)
 * COMPLETED / FAILED   the provider call ended (success / any exception)
 * CANCELLED  the caller gave up or was interrupted before or while holding a slot
 * TIMED_OUT  the caller's maximum wait expired while QUEUED
 * EXPIRED    a GRANTED/RUNNING lease ran out (owner crashed, was frozen or was too slow)
 * REJECTED   never queued: the queue was full or the user already had too many jobs in flight
 *
 * A ticket is a coordination record only. It never carries a prompt, an image or an answer.
 */
public enum AiJobStatus {
    QUEUED, GRANTED, RUNNING, COMPLETED, FAILED, CANCELLED, TIMED_OUT, EXPIRED, REJECTED;

    /** States that hold a global execution slot. */
    public static final List<AiJobStatus> HOLDING_SLOT = List.of(GRANTED, RUNNING);
    /** States that count against a user's in-flight limit. */
    public static final List<AiJobStatus> IN_FLIGHT = List.of(QUEUED, GRANTED, RUNNING);

    public boolean isTerminal() {
        return this != QUEUED && this != GRANTED && this != RUNNING;
    }
}
