package com.ft.forma.ai.scheduler;

import com.ft.forma.entity.identity.UserPlan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The ordering rule of the shared queue, as pure logic (unit-testable, no database).
 *
 *   score = secondsWaited + boostSeconds        (higher goes first)
 *
 * PREMIUM tickets get a head start of {@code premiumHeadStartSeconds}; FREE gets 0. Everybody ages
 * at the same speed, so a FREE ticket that has waited longer than the head start outranks every
 * PREMIUM ticket that arrived after that point: continuous Premium load can delay Free by at most
 * the head start (plus the tickets that were already ahead), never starve it.
 *
 * The boost is stored on the ticket when it is created, so changing the configuration never
 * reorders tickets that are already waiting.
 */
public final class AiJobQueuePolicy {

    private AiJobQueuePolicy() {}

    /** One waiting ticket as read from the database (waitedSeconds is measured with the DATABASE clock). */
    public record Candidate(UUID id, double waitedSeconds, int boostSeconds) {
        public double score() { return waitedSeconds + boostSeconds; }
    }

    public static int boostSeconds(UserPlan plan, int premiumHeadStartSeconds) {
        return plan == UserPlan.PREMIUM ? Math.max(0, premiumHeadStartSeconds) : 0;
    }

    /** The ids of the {@code free} tickets that should be granted next, best first. */
    public static List<UUID> pick(List<Candidate> queued, int free) {
        if (free <= 0 || queued.isEmpty()) return List.of();
        List<Candidate> sorted = new ArrayList<>(queued);
        sorted.sort(Comparator
                .comparingDouble(Candidate::score).reversed()
                .thenComparing(Comparator.comparingDouble(Candidate::waitedSeconds).reversed())
                .thenComparing(Candidate::id));
        List<UUID> out = new ArrayList<>(Math.min(free, sorted.size()));
        for (int i = 0; i < sorted.size() && out.size() < free; i++) out.add(sorted.get(i).id());
        return out;
    }
}
