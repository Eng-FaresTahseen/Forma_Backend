package com.ft.forma.ai.scheduler;

import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The ordering rule (pure logic): Premium head start, Free aging, bounded grants. */
class AiJobQueuePolicyTest {

    private static AiJobQueuePolicy.Candidate c(UUID id, double waited, UserPlan plan) {
        return new AiJobQueuePolicy.Candidate(id, waited, AiJobQueuePolicy.boostSeconds(plan, 15));
    }

    @Test
    void premiumGoesBeforeFreeThatArrivedAtTheSameTime() {
        UUID free = UUID.randomUUID(), premium = UUID.randomUUID();
        List<UUID> next = AiJobQueuePolicy.pick(List.of(c(free, 2, UserPlan.FREE), c(premium, 2, UserPlan.PREMIUM)), 1);
        assertEquals(List.of(premium), next);
    }

    @Test
    void premiumStillWinsWhenFreeWaitedLessThanTheHeadStart() {
        UUID free = UUID.randomUUID(), premium = UUID.randomUUID();
        // free waited 10s, premium just arrived: 10 < 0 + 15
        assertEquals(List.of(premium), AiJobQueuePolicy.pick(
                List.of(c(free, 10, UserPlan.FREE), c(premium, 0, UserPlan.PREMIUM)), 1));
    }

    @Test
    void anAgedFreeRequestOutranksNewerPremiumSoItCannotStarve() {
        UUID free = UUID.randomUUID(), premium = UUID.randomUUID();
        // free waited 16s, premium just arrived: 16 > 0 + 15
        assertEquals(List.of(free), AiJobQueuePolicy.pick(
                List.of(c(premium, 0, UserPlan.PREMIUM), c(free, 16, UserPlan.FREE)), 1));
    }

    @Test
    void sameClassIsFirstComeFirstServed() {
        UUID older = UUID.randomUUID(), newer = UUID.randomUUID();
        assertEquals(List.of(older, newer), AiJobQueuePolicy.pick(
                List.of(c(newer, 1, UserPlan.FREE), c(older, 5, UserPlan.FREE)), 2));
    }

    @Test
    void neverGrantsMoreThanTheFreeSlots() {
        List<AiJobQueuePolicy.Candidate> many = List.of(
                c(UUID.randomUUID(), 1, UserPlan.FREE), c(UUID.randomUUID(), 2, UserPlan.FREE),
                c(UUID.randomUUID(), 3, UserPlan.PREMIUM));
        assertEquals(2, AiJobQueuePolicy.pick(many, 2).size());
        assertTrue(AiJobQueuePolicy.pick(many, 0).isEmpty());
        assertTrue(AiJobQueuePolicy.pick(List.of(), 3).isEmpty());
    }

    @Test
    void headStartIsZeroForFreeAndNeverNegative() {
        assertEquals(0, AiJobQueuePolicy.boostSeconds(UserPlan.FREE, 15));
        assertEquals(15, AiJobQueuePolicy.boostSeconds(UserPlan.PREMIUM, 15));
        assertEquals(0, AiJobQueuePolicy.boostSeconds(UserPlan.PREMIUM, -3));
    }
}
