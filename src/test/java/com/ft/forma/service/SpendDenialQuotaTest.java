package com.ft.forma.service;

import com.ft.forma.ai.*;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** A global spend-guard denial must not consume the user's allowance (3B-3): reserve then refund, answered 503. */
class SpendDenialQuotaTest {

    private final UUID userId = UUID.randomUUID();
    private final CoachContextBuilder context = mock(CoachContextBuilder.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CoachQuotaService quota = mock(CoachQuotaService.class);
    private final AiRouter router = mock(AiRouter.class);
    private final CoachPlans plans = new CoachPlans("gemini-3.5-flash-lite", "", 10, 6, 800, 100, 12, 1500, "", "");
    private final CoachService service = new CoachService(context, users, quota, plans, router);

    @Test
    void aBudgetDenialIsRefundedExactlyOnceAndMapsTo503() {
        User u = mock(User.class);
        when(u.getEffectivePlan()).thenReturn(UserPlan.FREE);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(context.build(userId)).thenReturn("PROFILE: x\n");
        when(router.hasConfiguredProvider(UserPlan.FREE, AiCapability.TEXT)).thenReturn(true);
        when(quota.consume(userId)).thenReturn(1);
        when(router.generate(any(), any())).thenThrow(
                new AiUnavailableException(AiUnavailableException.Reason.BUDGET_EXHAUSTED, "No AI model is currently allowed to run"));

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> service.chat(userId, "hi", List.of()));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
        assertFalse(String.valueOf(e.getReason()).toLowerCase().contains("budget")); // spend is never explained to users
        verify(quota, times(1)).refund(userId);
    }
}
