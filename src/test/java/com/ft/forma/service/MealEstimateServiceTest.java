package com.ft.forma.service;

import com.ft.forma.ai.*;
import com.ft.forma.dto.NutritionDtos.MealEstimateResponse;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MealEstimateServiceTest {

    private static final String GOOD = """
            {"name":"Eggs on toast","proteinG":20,"carbsG":30,"fatG":14,"confidence":"medium","note":"2 eggs"}
            """;

    private final UUID userId = UUID.randomUUID();
    private final UserRepository users = mock(UserRepository.class);
    private final CoachQuotaService quota = mock(CoachQuotaService.class);
    private final CoachPlans plans = mock(CoachPlans.class);
    private final AiGateway ai = mock(AiGateway.class);
    private final MealEstimateService service = new MealEstimateService(users, quota, plans, ai, 1);

    @BeforeEach
    void freeUser() {
        User u = mock(User.class);
        when(u.getEffectivePlan()).thenReturn(UserPlan.FREE);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(plans.forPlan(UserPlan.FREE)).thenReturn(new CoachPlans.PlanLimits("FREE", 10, 6, 800, "m", ""));
        when(ai.hasConfiguredProvider(UserPlan.FREE, AiCapability.TEXT)).thenReturn(true);
        when(quota.consume(userId)).thenReturn(1);
    }

    private static AiResponse reply(String text) {
        return new AiResponse(text, AiProviderType.GEMINI, "m", 1, 1, 5);
    }

    private HttpStatus failure() {
        var e = assertThrows(ResponseStatusException.class, () -> service.estimate(userId, "2 eggs"));
        return HttpStatus.valueOf(e.getStatusCode().value());
    }

    @Test
    void successMatchesTheAppContractAndUsesOneMessage() {
        when(ai.generate(any(), any())).thenReturn(reply(GOOD));
        MealEstimateResponse r = service.estimate(userId, "2 eggs on toast");
        assertEquals("Eggs on toast", r.name());
        assertEquals(20, r.proteinG());
        assertEquals(326, r.kcal());
        assertEquals("MEDIUM", r.confidence());
        verify(quota).consume(userId);
        verify(quota, never()).refund(any());
    }

    @Test
    void emptyAndTooLongDescriptionsChargeNothing() {
        for (String bad : new String[] {"   ", "x".repeat(301)}) {
            var e = assertThrows(ResponseStatusException.class, () -> service.estimate(userId, bad));
            assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        }
        verifyNoInteractions(ai, quota);
    }

    @Test
    void malformedOutputIsRetriedOnceThenRefunded() {
        when(ai.generate(any(), any())).thenReturn(reply("about 300 calories"));
        assertEquals(HttpStatus.BAD_GATEWAY, failure());
        verify(ai, times(2)).generate(any(), any());
        verify(quota).refund(userId);
    }

    @Test
    void noConfiguredProviderIs503AndChargesNothing() {
        when(ai.hasConfiguredProvider(UserPlan.FREE, AiCapability.TEXT)).thenReturn(false);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure());
        verifyNoInteractions(quota);
    }

    @Test
    void unavailableProvidersRefund() {
        when(ai.generate(any(), any()))
                .thenThrow(new AiUnavailableException(AiUnavailableException.Reason.BUDGET_EXHAUSTED, "x"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure());
        verify(quota).refund(userId);
    }

    @Test
    void dailyAllowanceDenialMakesNoAiCall() {
        when(quota.consume(userId)).thenReturn(11);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, failure());
        verify(ai, never()).generate(any(), any());
        verify(quota).refund(userId);
    }

    @Test
    void monthlyQuotaDenialKeepsItsOwnExceptionAndRefunds() {
        AiQuotaException denied = mock(AiQuotaException.class);
        when(ai.generate(any(), any())).thenThrow(denied);
        assertSame(denied, assertThrows(AiQuotaException.class, () -> service.estimate(userId, "2 eggs")));
        verify(quota).refund(userId);
    }
}
