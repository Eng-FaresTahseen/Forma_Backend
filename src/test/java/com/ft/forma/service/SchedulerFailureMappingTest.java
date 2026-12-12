package com.ft.forma.service;

import com.ft.forma.ai.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.logic.ImageValidator;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 2C-1: what the feature services do when the scheduler refuses (queue full / wait expired -> 503,
 * too many jobs of one user -> 429) and that the reserved quota is given back exactly once.
 * The gateway is mocked: this checks the service-layer mapping only.
 */
class SchedulerFailureMappingTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F'};

    private final UUID userId = UUID.randomUUID();
    private final UserRepository users = mock(UserRepository.class);
    private final AiGateway gateway = mock(AiGateway.class);

    private void user(UserPlan plan) {
        User u = mock(User.class);
        when(u.getEffectivePlan()).thenReturn(plan);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(gateway.hasConfiguredProvider(any(), any())).thenReturn(true);
    }

    @Test
    void coachChatMapsOverloadTo503AndTooManyTo429AndRefundsOncePerFailure() {
        user(UserPlan.FREE);
        CoachContextBuilder context = mock(CoachContextBuilder.class);
        when(context.build(userId)).thenReturn("");
        CoachQuotaService quota = mock(CoachQuotaService.class);
        when(quota.consume(userId)).thenReturn(1);
        CoachPlans plans = new CoachPlans("gemini-3.5-flash-lite", "", 10, 6, 800, 100, 12, 1500, "", "");
        CoachService service = new CoachService(context, users, quota, plans, gateway);

        when(gateway.generate(any(), any())).thenThrow(
                new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, "full"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.chat(userId, "q", null)).getStatusCode());
        verify(quota, times(1)).refund(userId);

        doThrow(new AiUnavailableException(AiUnavailableException.Reason.TOO_MANY_REQUESTS, "mine"))
                .when(gateway).generate(any(), any());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(ResponseStatusException.class, () -> service.chat(userId, "q", null)).getStatusCode());
        verify(quota, times(2)).refund(userId); // one refund per failed request, never two for the same one
    }

    @Test
    void foodAnalysisMapsSchedulerRefusalsAndRefundsOnce() {
        user(UserPlan.PREMIUM);
        ImageQuotaService quota = mock(ImageQuotaService.class);
        when(quota.dailyLimit(UserPlan.PREMIUM)).thenReturn(5);
        when(quota.reserve(userId, UserPlan.PREMIUM)).thenReturn(true);
        FoodAnalysisService service = new FoodAnalysisService(users, quota, new ImageValidator(3_000_000), gateway, 2000, 1);

        when(gateway.generate(any(), any())).thenThrow(
                new AiUnavailableException(AiUnavailableException.Reason.OVERLOADED, "full"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null)).getStatusCode());
        verify(quota, times(1)).refund(userId);

        doThrow(new AiUnavailableException(AiUnavailableException.Reason.TOO_MANY_REQUESTS, "mine"))
                .when(gateway).generate(any(), any());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(ResponseStatusException.class,
                () -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null)).getStatusCode());
        verify(quota, times(2)).refund(userId);
    }

    @Test
    void theRouterIsStillAnAiGatewaySoExistingTestsAndWiringKeepWorking() {
        assertTrue(AiGateway.class.isAssignableFrom(AiRouter.class));
    }
}
