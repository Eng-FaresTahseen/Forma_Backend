package com.ft.forma.service;

import com.ft.forma.dto.CoachDtos.MonthlyUsage;
import com.ft.forma.dto.CoachDtos.UsageResponse;
import com.ft.forma.entity.common.AiUsageLedger;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 3C-2E: monthly usage API numbers, percentages, ownership and Flutter-compatible response shapes. */
class AiQuotaUsageServiceTest {

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant END = Instant.parse("2027-01-01T00:00:00Z");
    private static final AiUsageLedgerPeriods.Period PERIOD = new AiUsageLedgerPeriods.Period(START, END);

    private static PlanAiEntitlement ent(long tokens, String budget) {
        return new PlanAiEntitlement("PRO", true, tokens, null, null, new BigDecimal(budget), FeatureAccess.ENABLED,
                FeatureAccess.LIMITED, FeatureAccess.DISABLED, FeatureAccess.ENABLED);
    }

    @Test
    void percentageIsTotalOverLimitClampedAndZeroSafe() {
        assertEquals(25.0, AiQuotaUsageService.percent(250, 1000L));
        assertEquals(100.0, AiQuotaUsageService.percent(5000, 1000L));   // overage: display is clamped
        assertEquals(0.0, AiQuotaUsageService.percent(10, 0L));
        assertEquals(0.0, AiQuotaUsageService.percent(10, null));
        assertEquals(0.0, AiQuotaUsageService.percent(0, 1000L));
    }

    @Test
    void monthlyBlockHasTotalsRemainingExhaustionAndFeatures() {
        MonthlyUsage m = AiQuotaUsageService.build("PRO", "Pro", PERIOD, 600, 300, 900, new BigDecimal("0.01"), ent(1000, "1.00"));
        assertEquals(900, m.totalTokens());
        assertEquals(600, m.inputTokens());
        assertEquals(300, m.outputTokens());
        assertEquals(1000L, m.monthlyTokenLimit());
        assertEquals(100L, m.remainingTokens());
        assertEquals(90.0, m.tokenUsagePercent());
        assertFalse(m.tokensExhausted());
        assertFalse(m.quotaExhausted());
        assertEquals(START, m.periodStart());
        assertEquals(END, m.periodEnd());
        assertEquals("DISABLED", m.features().get("NUTRITION_PLAN"));
        assertEquals("LIMITED", m.features().get("WORKOUT_PLAN"));
    }

    @Test
    void exhaustedByTokensOrByTheInternalBudgetWithoutExposingMoney() {
        assertTrue(AiQuotaUsageService.build("PRO", "Pro", PERIOD, 0, 0, 1000, BigDecimal.ZERO, ent(1000, "1.00")).tokensExhausted());
        MonthlyUsage byCost = AiQuotaUsageService.build("PRO", "Pro", PERIOD, 1, 1, 2, new BigDecimal("1.00"), ent(1000, "1.00"));
        assertFalse(byCost.tokensExhausted());
        assertTrue(byCost.quotaExhausted());
        assertEquals(0L, AiQuotaUsageService.build("PRO", "Pro", PERIOD, 0, 0, 5000, BigDecimal.ZERO, ent(1000, "1.00")).remainingTokens());
        // no money field exists on the DTO
        for (var c : MonthlyUsage.class.getRecordComponents()) {
            assertFalse(c.getName().toLowerCase().contains("usd") || c.getName().toLowerCase().contains("cost"), c.getName());
        }
    }

    @Test
    void noEntitlementIsReportedAsExhaustedWithDisabledFeaturesAndNullLimit() {
        MonthlyUsage m = AiQuotaUsageService.build("MAX", "Max", PERIOD, 0, 0, 0, BigDecimal.ZERO, null);
        assertNull(m.monthlyTokenLimit());
        assertNull(m.remainingTokens());
        assertTrue(m.quotaExhausted());
        assertEquals("DISABLED", m.features().get("COACH"));
    }

    @Test
    void serviceReadsOnlyTheAuthenticatedUsersOwnLedgerAndPlan() {
        UserRepository users = mock(UserRepository.class);
        PlanEntitlementService ents = mock(PlanEntitlementService.class);
        PlanCatalogueService cat = mock(PlanCatalogueService.class);
        AiUsageLedgerService ledgers = mock(AiUsageLedgerService.class);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        User ua = mock(User.class), ub = mock(User.class);
        when(ua.getEffectivePlan()).thenReturn(UserPlan.PRO);
        when(ub.getEffectivePlan()).thenReturn(UserPlan.FREE);
        when(users.findById(a)).thenReturn(Optional.of(ua));
        when(users.findById(b)).thenReturn(Optional.of(ub));
        when(users.findById(argThat(id -> !a.equals(id) && !b.equals(id)))).thenReturn(Optional.empty());
        when(ents.findEffective(any())).thenReturn(Optional.of(ent(1000, "1.00")));
        when(cat.find(any())).thenReturn(Optional.<PlanDefinition>empty());
        when(ledgers.currentPeriod()).thenReturn(PERIOD);
        AiUsageLedger la = mock(AiUsageLedger.class), lb = mock(AiUsageLedger.class);
        when(la.getTotalTokens()).thenReturn(100L);
        when(lb.getTotalTokens()).thenReturn(700L);
        when(la.getProviderCostUsd()).thenReturn(BigDecimal.ZERO);
        when(lb.getProviderCostUsd()).thenReturn(BigDecimal.ZERO);
        when(ledgers.refresh(a, PERIOD)).thenReturn(la);
        when(ledgers.refresh(b, PERIOD)).thenReturn(lb);

        AiQuotaUsageService s = new AiQuotaUsageService(users, ents, cat, ledgers);

        assertEquals(100, s.currentMonth(a).orElseThrow().totalTokens());
        assertEquals(700, s.currentMonth(b).orElseThrow().totalTokens());
        verify(ledgers, never()).refresh(argThat(id -> !a.equals(id) && !b.equals(id)), any());
        assertTrue(s.currentMonth(UUID.randomUUID()).isEmpty());   // unknown user: nothing, never someone else's data
    }

    @Test
    void ledgerFailureFallsBackWithoutThrowing() {
        UserRepository users = mock(UserRepository.class);
        PlanEntitlementService ents = mock(PlanEntitlementService.class);
        PlanCatalogueService cat = mock(PlanCatalogueService.class);
        AiUsageLedgerService ledgers = mock(AiUsageLedgerService.class);
        UUID a = UUID.randomUUID();
        User ua = mock(User.class);
        when(ua.getEffectivePlan()).thenReturn(UserPlan.PRO);
        when(users.findById(a)).thenReturn(Optional.of(ua));
        when(ents.findEffective(any())).thenReturn(Optional.of(ent(1000, "1.00")));
        when(cat.find(any())).thenReturn(Optional.empty());
        when(ledgers.currentPeriod()).thenReturn(PERIOD);
        when(ledgers.refresh(any(), any())).thenThrow(new IllegalStateException("db"));
        when(ledgers.findCurrent(a)).thenReturn(Optional.empty());
        assertEquals(0, new AiQuotaUsageService(users, ents, cat, ledgers).currentMonth(a).orElseThrow().totalTokens());
    }

    // ---------------------------------------------------------------- 14: Flutter compatibility

    @Test
    void existingUsageResponseShapesAndFieldsAreUnchanged() {
        UsageResponse old3 = new UsageResponse("PRO", 5, 10);
        assertEquals("PRO", old3.plan());
        assertEquals(5, old3.remaining());
        assertEquals(10, old3.dailyLimit());
        assertNull(old3.tokens());
        assertNull(old3.monthly());
        assertNull(new UsageResponse("PRO", 5, 10, null).monthly());
        assertEquals("plan,remaining,dailyLimit,tokens,monthly",
                String.join(",", java.util.Arrays.stream(UsageResponse.class.getRecordComponents()).map(c -> c.getName()).toList()));
    }
}
