package com.ft.forma.ai.quota;

import com.ft.forma.ai.*;
import com.ft.forma.ai.spend.SpendEstimator;
import com.ft.forma.entity.common.AiQuotaReservation;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.service.AiQuotaException;
import com.ft.forma.service.AiQuotaReservationService;
import com.ft.forma.service.AiQuotaReservationService.SettlementRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.ft.forma.service.AiQuotaException.Reason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 3C-2E: the shared quota lifecycle around every AI operation (mock based, no database, no providers). */
class QuotaEnforcingAiGatewayTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID RID = UUID.randomUUID();

    private AiGateway delegate;
    private AiRouter router;
    private SpendEstimator estimator;
    private AiQuotaReservationService quota;
    private AiUsageEventRepository events;
    private QuotaEnforcingAiGateway gateway;

    private final ModelSpec m1 = new ModelSpec(AiProviderType.GROQ, "a", Set.of(AiCapability.TEXT, AiCapability.VISION));
    private final ModelSpec m2 = new ModelSpec(AiProviderType.GEMINI, "b", Set.of(AiCapability.TEXT, AiCapability.VISION));

    @BeforeEach
    void setUp() {
        delegate = mock(AiGateway.class);
        router = mock(AiRouter.class);
        estimator = mock(SpendEstimator.class);
        quota = mock(AiQuotaReservationService.class);
        events = mock(AiUsageEventRepository.class);
        gateway = new QuotaEnforcingAiGateway(delegate, router, estimator, quota, events, 3, 1.0, Clock.systemUTC());
        when(router.plannedOrder(any(), any())).thenReturn(List.of(m1, m2));
        when(estimator.estimate(any(), any(), any(), any())).thenReturn(priced("0.001", 100, 50));
        when(quota.reserve(eq(USER), anyString(), anyLong(), any(), anyString())).thenReturn(reservation());
        when(events.operationCost(eq(USER), any())).thenReturn(rows(new BigDecimal("0.0030"), 0L));
    }

    // ---------------------------------------------------------------- helpers

    private static SpendEstimator.Estimate priced(String usd, int in, int out) {
        return new SpendEstimator.Estimate(SpendEstimator.Kind.PRICED, new BigDecimal(usd), in, out, "v1");
    }

    private static AiQuotaReservationService.Reservation reservation() {
        return new AiQuotaReservationService.Reservation(RID, USER, "COACH_CHAT", 1, BigDecimal.ONE,
                AiQuotaReservation.Status.RESERVED, Instant.now(), Instant.now().plusSeconds(300), null, false);
    }

    private static List<Object[]> rows(BigDecimal sum, long unknown) {
        List<Object[]> l = new ArrayList<>();
        l.add(new Object[]{sum, unknown});
        return l;
    }

    private static AiRequest text() {
        return new AiRequest("sys", List.of(AiMessage.user("hi")), 200, "", AiCapability.TEXT);
    }

    private static AiRequest vision() {
        return AiRequest.withImages("sys", List.of(AiMessage.user("what is this")), 300, "",
                List.of(new ImageInput(new byte[]{1, 2, 3}, "image/jpeg")));
    }

    private static AiResponse ok() {
        return AiResponse.of("answer", AiProviderType.GROQ, "a", TokenUsage.reported(100, 40, 140, null, null, null));
    }

    private static AiRouter.CallContext ctx(String feature) {
        return new AiRouter.CallContext(USER, UserPlan.PRO, feature);
    }

    // ---------------------------------------------------------------- 1, 7: coach lifecycle, exactly once

    @Test
    void coachReservesThenExecutesThenSettlesOnceWithTheSameOperationId() {
        when(delegate.generate(any(), any())).thenReturn(ok());

        AiResponse r = gateway.generate(ctx("COACH_CHAT"), text());

        assertEquals("answer", r.text());
        ArgumentCaptor<AiRouter.CallContext> sent = ArgumentCaptor.forClass(AiRouter.CallContext.class);
        ArgumentCaptor<SettlementRequest> settled = ArgumentCaptor.forClass(SettlementRequest.class);
        InOrder o = inOrder(quota, delegate);
        o.verify(quota).reserve(eq(USER), eq("COACH_CHAT"), anyLong(), any(), startsWith("op:"));
        o.verify(delegate).generate(sent.capture(), any());
        o.verify(quota).settle(eq(USER), eq(RID), settled.capture());
        assertNotNull(sent.getValue().operationId());
        assertEquals(sent.getValue().operationId(), settled.getValue().operationId());   // one logical operation
        assertFalse(settled.getValue().failedOperation());
        assertEquals(140L, settled.getValue().totalTokens());
        assertEquals(new BigDecimal("0.0030"), settled.getValue().actualCostUsd());
        verify(quota, times(1)).settle(any(), any(), any());
        verify(quota, never()).releaseUnused(any(), any());
    }

    // ---------------------------------------------------------------- 2: structured plans use the same lifecycle

    @Test
    void workoutAndNutritionPlanOperationsUseTheSameLifecycle() {
        when(delegate.generate(any(), any())).thenReturn(ok());
        for (String feature : List.of("COACH_WORKOUT_PLAN", "COACH_NUTRITION_PLAN", "COACH_SUMMARY")) {
            reset(quota);
            when(quota.reserve(eq(USER), eq(feature), anyLong(), any(), anyString())).thenReturn(reservation());
            gateway.generate(ctx(feature), text());
            InOrder o = inOrder(quota);
            o.verify(quota).reserve(eq(USER), eq(feature), anyLong(), any(), anyString());
            o.verify(quota).settle(eq(USER), eq(RID), any());
        }
    }

    // ---------------------------------------------------------------- 3: food image analysis

    @Test
    void foodImageAnalysisReservesUnderItsOwnFeatureForTheVisionChain() {
        when(delegate.generate(any(), any())).thenReturn(ok());
        gateway.generate(ctx("FOOD_IMAGE_ANALYSIS"), vision());

        verify(router).plannedOrder(UserPlan.PRO, AiCapability.VISION);
        // the estimator saw the image request (it prices vision input) for each candidate
        verify(estimator, times(2)).estimate(any(), any(), argThat(q -> q.capability() == AiCapability.VISION), any());
        verify(quota).reserve(eq(USER), eq("FOOD_IMAGE_ANALYSIS"), anyLong(), any(), anyString());
        verify(quota).settle(eq(USER), eq(RID), any());
    }

    // ---------------------------------------------------------------- 4, 5, 6: refusals happen before the provider

    @Test
    void disabledFeatureTokensExhaustedAndCostExhaustedNeverReachTheProvider() {
        for (var reason : List.of(FEATURE_DISABLED, TOKENS_EXHAUSTED, COST_EXHAUSTED, PLAN_NOT_ENTITLED)) {
            reset(quota, delegate);
            when(quota.reserve(any(), any(), anyLong(), any(), any())).thenThrow(new AiQuotaException(reason, "no"));
            var e = assertThrows(AiQuotaException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));
            assertEquals(reason, e.reason());
            verifyNoInteractions(delegate);
            verify(quota, never()).settle(any(), any(), any());
            verify(quota, never()).releaseUnused(any(), any());
        }
    }

    // ---------------------------------------------------------------- 8: provider failure

    @Test
    void providerFailureWithRecordedAttemptsIsSettledAsFailedBillableNotReleased() {
        when(delegate.generate(any(), any())).thenThrow(new AiUnavailableException(AiUnavailableException.Reason.FAILED, "x"));

        assertThrows(AiUnavailableException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));

        ArgumentCaptor<SettlementRequest> c = ArgumentCaptor.forClass(SettlementRequest.class);
        verify(quota, times(1)).settle(eq(USER), eq(RID), c.capture());
        assertTrue(c.getValue().failedOperation());
        assertEquals(new BigDecimal("0.0030"), c.getValue().actualCostUsd());   // billable failed attempts are kept
        verify(quota, never()).releaseUnused(any(), any());
    }

    @Test
    void failureBeforeAnyProviderAttemptReleasesTheReservation() {
        when(delegate.generate(any(), any())).thenThrow(new AiUnavailableException(AiUnavailableException.Reason.BUDGET_EXHAUSTED, "x"));
        when(quota.settle(any(), any(), any())).thenThrow(new AiQuotaException(USAGE_NOT_RECORDED, "none"));

        assertThrows(AiUnavailableException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));

        verify(quota, times(1)).releaseUnused(USER, RID);
    }

    @Test
    void contentRefusalIsSettledAsFailedAndStillPropagates() {
        when(delegate.generate(any(), any())).thenThrow(new AiProviderException(FailureKind.BLOCKED, "blocked"));
        assertThrows(AiProviderException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));
        verify(quota, times(1)).settle(eq(USER), eq(RID), argThat(SettlementRequest::failedOperation));
    }

    // ---------------------------------------------------------------- 9: fallback is ONE settlement

    @Test
    void fallbackAttemptsProduceOneSettlementAndOneReservation() {
        // two stored attempts (a failed one on model a, the success on model b) share the operation id: still one settle
        when(delegate.generate(any(), any())).thenReturn(ok());
        gateway.generate(ctx("COACH_CHAT"), text());
        verify(quota, times(1)).reserve(any(), any(), anyLong(), any(), any());
        verify(quota, times(1)).settle(any(), any(), any());
    }

    @Test
    void callerSuppliedOperationIdIsKept() {
        UUID op = UUID.randomUUID();
        when(delegate.generate(any(), any())).thenReturn(ok());
        gateway.generate(new AiRouter.CallContext(USER, UserPlan.PRO, "COACH_CHAT", op), text());
        verify(quota).reserve(eq(USER), any(), anyLong(), any(), eq("op:" + op));
        verify(quota).settle(eq(USER), eq(RID), argThat(q -> op.equals(q.operationId())));
    }

    // ---------------------------------------------------------------- 10: unexpected failures

    @Test
    void unexpectedRuntimeExceptionAndErrorsAreCleanedUpAndRethrown() {
        when(delegate.generate(any(), any())).thenThrow(new IllegalStateException("boom"));
        assertThrows(IllegalStateException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));
        verify(quota, times(1)).settle(eq(USER), eq(RID), argThat(SettlementRequest::failedOperation));

        reset(quota, delegate);
        when(quota.reserve(any(), any(), anyLong(), any(), any())).thenReturn(reservation());
        when(delegate.generate(any(), any())).thenThrow(new OutOfMemoryError("x"));
        assertThrows(OutOfMemoryError.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));
        verify(quota, times(1)).settle(eq(USER), eq(RID), any());
    }

    // ---------------------------------------------------------------- 11: settlement failure preserves state

    @Test
    void settlementFailureAfterAnAnswerKeepsTheAnswerAndDoesNotReleaseOrFakeASettlement() {
        when(delegate.generate(any(), any())).thenReturn(ok());
        when(quota.settle(any(), any(), any())).thenThrow(new IllegalStateException("db down"));

        AiResponse r = gateway.generate(ctx("COACH_CHAT"), text());

        assertEquals("answer", r.text());
        verify(quota, times(1)).settle(any(), any(), any());
        verify(quota, never()).releaseUnused(any(), any());   // left RESERVED for the reaper; events remain authoritative
    }

    @Test
    void settlementFailureOnTheFailurePathNeverMasksTheOriginalException() {
        when(delegate.generate(any(), any())).thenThrow(new AiUnavailableException(AiUnavailableException.Reason.BUSY, "x"));
        when(quota.settle(any(), any(), any())).thenThrow(new IllegalStateException("db down"));
        assertThrows(AiUnavailableException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));
        verify(quota, never()).releaseUnused(any(), any());
    }

    @Test
    void unrecordedUsageAfterASuccessReleasesInsteadOfSettling() {
        when(delegate.generate(any(), any())).thenReturn(ok());
        when(quota.settle(any(), any(), any())).thenThrow(new AiQuotaException(USAGE_NOT_RECORDED, "none"));
        gateway.generate(ctx("COACH_CHAT"), text());
        verify(quota, times(1)).releaseUnused(USER, RID);
    }

    // ---------------------------------------------------------------- nothing to call

    @Test
    void noConfiguredProviderReservesNothing() {
        when(router.plannedOrder(any(), any())).thenReturn(List.of());
        when(delegate.generate(any(), any())).thenThrow(new AiUnavailableException(AiUnavailableException.Reason.NOT_CONFIGURED, "x"));
        assertThrows(AiUnavailableException.class, () -> gateway.generate(ctx("COACH_CHAT"), text()));
        verifyNoInteractions(quota);
    }

    // ---------------------------------------------------------------- estimation policy

    @Test
    void estimateSumsTheCandidateCostsAndBoundsTokensByInputPlusOutput() {
        var e = gateway.estimate(List.of(m1, m2), text());
        assertEquals(new BigDecimal("0.0020000000"), e.costUsd());   // 2 candidates x 0.001 (safety factor 1.0)
        assertEquals(100 + 200, e.tokens());                          // input 100 + the request's maxOutputTokens (200 > 50)
    }

    @Test
    void estimateConsidersAtMostMaxCandidateAttempts() {
        var g = new QuotaEnforcingAiGateway(delegate, router, estimator, quota, events, 1, 1.0, Clock.systemUTC());
        assertEquals(new BigDecimal("0.0010000000"), g.estimate(List.of(m1, m2), text()).costUsd());
    }

    @Test
    void unknownPriceIsNeverFreeTheCostIsLeftNullSoTheReservationPolicyDecides() {
        when(estimator.estimate(eq(AiProviderType.GEMINI), any(), any(), any()))
                .thenReturn(new SpendEstimator.Estimate(SpendEstimator.Kind.UNKNOWN, null, 100, 200, null));
        assertNull(gateway.estimate(List.of(m1, m2), text()).costUsd());
    }

    @Test
    void zeroPricedChainReservesAPositiveSymbolicMinimum() {
        when(estimator.estimate(any(), any(), any(), any()))
                .thenReturn(new SpendEstimator.Estimate(SpendEstimator.Kind.ZERO, BigDecimal.ZERO, 100, 50, "v"));
        assertTrue(gateway.estimate(List.of(m1), text()).costUsd().signum() > 0);
    }

    @Test
    void safetyFactorScalesTheReservation() {
        var g = new QuotaEnforcingAiGateway(delegate, router, estimator, quota, events, 3, 2.0, Clock.systemUTC());
        var e = g.estimate(List.of(m1), text());
        assertEquals(new BigDecimal("0.0020000000"), e.costUsd());
        assertEquals(200 + 200, e.tokens());
    }

    @Test
    void unknownEventCostIsPassedAsNullNeverZero() {
        when(delegate.generate(any(), any())).thenReturn(ok());
        when(events.operationCost(eq(USER), any())).thenReturn(rows(new BigDecimal("0.001"), 1L));
        gateway.generate(ctx("COACH_CHAT"), text());
        verify(quota).settle(eq(USER), eq(RID), argThat(q -> q.actualCostUsd() == null));
    }
}
