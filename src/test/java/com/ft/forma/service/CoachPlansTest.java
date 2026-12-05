package com.ft.forma.service;

import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.service.CoachPlans.PlanLimits;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Plain unit tests (no Spring, no database, no network) for what each plan gets. */
class CoachPlansTest {

    /** The same defaults as application.properties. */
    private static CoachPlans defaults() {
        return new CoachPlans("gemini-3.5-flash-lite", "", 10, 6, 800, 100, 12, 1500, "", "");
    }

    @Test
    void premiumGetsMoreThanFree() {
        CoachPlans plans = defaults();
        PlanLimits free = plans.forPlan(UserPlan.FREE);
        PlanLimits premium = plans.forPlan(UserPlan.PREMIUM);

        assertEquals("FREE", free.name());
        assertEquals("PREMIUM", premium.name());
        assertTrue(premium.dailyMessages() > free.dailyMessages());
        assertTrue(premium.historyTurns() > free.historyTurns());
        assertTrue(premium.maxOutputTokens() > free.maxOutputTokens());
    }

    @Test
    void defaultLimitsAreTenAndHundredMessagesPerDay() {
        CoachPlans plans = defaults();
        assertEquals(10, plans.forPlan(UserPlan.FREE).dailyMessages());
        assertEquals(100, plans.forPlan(UserPlan.PREMIUM).dailyMessages());
    }

    @Test
    void premiumUsesTheFreeModelUnlessItHasItsOwn() {
        PlanLimits same = defaults().forPlan(UserPlan.PREMIUM);
        assertEquals("gemini-3.5-flash-lite", same.model());

        CoachPlans own = new CoachPlans("gemini-3.5-flash-lite", "", 10, 6, 800,
                100, 12, 1500, "gemini-3.5-flash", "LOW");
        assertEquals("gemini-3.5-flash", own.forPlan(UserPlan.PREMIUM).model());
        assertEquals("LOW", own.forPlan(UserPlan.PREMIUM).thinkingLevel());
        assertEquals("gemini-3.5-flash-lite", own.forPlan(UserPlan.FREE).model());
    }

    @Test
    void nonsenseSettingsNeverGoBelowOne() {
        CoachPlans plans = new CoachPlans("", "", 0, -5, 0, 0, 0, 0, "", "");
        assertEquals(1, plans.forPlan(UserPlan.FREE).dailyMessages());
        assertEquals(1, plans.forPlan(UserPlan.PREMIUM).maxOutputTokens());
        assertEquals("gemini-3.5-flash-lite", plans.forPlan(UserPlan.FREE).model());
    }
}
