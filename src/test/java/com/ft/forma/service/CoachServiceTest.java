package com.ft.forma.service;

import com.ft.forma.ai.*;
import com.ft.forma.dto.CoachDtos.ChatResponse;
import com.ft.forma.dto.CoachDtos.ChatTurn;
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

/**
 * CoachService with every collaborator mocked: quota reserve/refund, plan limits and the
 * mapping of router failures to HTTP statuses.
 */
class CoachServiceTest {

    private final UUID userId = UUID.randomUUID();
    private final CoachContextBuilder context = mock(CoachContextBuilder.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CoachQuotaService quota = mock(CoachQuotaService.class);
    private final AiRouter router = mock(AiRouter.class);
    private final CoachPlans plans =
            new CoachPlans("gemini-3.5-flash-lite", "", 10, 6, 800, 100, 12, 1500, "", "");
    private final CoachService service = new CoachService(context, users, quota, plans, router);

    private void userOnPlan(UserPlan plan) {
        User u = mock(User.class);
        when(u.getEffectivePlan()).thenReturn(plan);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(context.build(userId)).thenReturn("PROFILE: x\n");
        when(router.hasConfiguredProvider(plan, AiCapability.TEXT)).thenReturn(true);
    }

    @Test
    void successfulChatUsesOneMessageAndReturnsTheRemaining() {
        userOnPlan(UserPlan.FREE);
        when(quota.consume(userId)).thenReturn(3);
        when(router.generate(any(), any())).thenReturn(
                new AiResponse("Do squats", AiProviderType.GROQ, "m", 1, 1, 5));

        ChatResponse r = service.chat(userId, "what now?", List.of(new ChatTurn("user", "hi")));
        assertEquals("Do squats", r.reply());
        assertEquals("FREE", r.plan());
        assertEquals(7, r.remaining());
        assertEquals(10, r.dailyLimit());
        verify(quota, never()).refund(any());
    }

    @Test
    void theRequestUsesThePlansTokenAndHistoryLimits() {
        userOnPlan(UserPlan.PREMIUM);
        when(quota.consume(userId)).thenReturn(1);
        when(router.generate(any(), any())).thenReturn(
                new AiResponse("ok", AiProviderType.GEMINI, "m", 0, 0, 1));

        service.chat(userId, "q", null);
        var captor = org.mockito.ArgumentCaptor.forClass(AiRequest.class);
        var ctxCaptor = org.mockito.ArgumentCaptor.forClass(AiRouter.CallContext.class);
        verify(router).generate(ctxCaptor.capture(), captor.capture());
        assertEquals(1500, captor.getValue().maxOutputTokens());
        assertEquals(AiCapability.TEXT, captor.getValue().capability());
        assertEquals(UserPlan.PREMIUM, ctxCaptor.getValue().plan());
        assertEquals("COACH_CHAT", ctxCaptor.getValue().feature());
        assertTrue(captor.getValue().systemPrompt().contains("PROFILE: x"));
    }

    @Test
    void overTheDailyLimitIsRefusedAndRefunded() {
        userOnPlan(UserPlan.FREE);
        when(quota.consume(userId)).thenReturn(11);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> service.chat(userId, "q", null));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.getStatusCode());
        verify(quota).refund(userId);
        verify(router, never()).generate(any(), any());
    }

    @Test
    void premiumHasItsOwnHigherLimit() {
        userOnPlan(UserPlan.PREMIUM);
        when(quota.consume(userId)).thenReturn(50);
        when(router.generate(any(), any())).thenReturn(
                new AiResponse("ok", AiProviderType.GEMINI, "m", 0, 0, 1));
        assertEquals(50, service.chat(userId, "q", null).remaining());
    }

    @Test
    void noConfiguredProviderIs503AndCostsNothing() {
        userOnPlan(UserPlan.FREE);
        when(router.hasConfiguredProvider(UserPlan.FREE, AiCapability.TEXT)).thenReturn(false);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> service.chat(userId, "q", null));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
        verify(quota, never()).consume(any());
    }

    @Test
    void routerFailuresAreMappedAndTheMessageIsGivenBack() {
        userOnPlan(UserPlan.FREE);
        when(quota.consume(userId)).thenReturn(1);

        when(router.generate(any(), any())).thenThrow(
                new AiUnavailableException(AiUnavailableException.Reason.BUSY, "x"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, () -> service.chat(userId, "q", null)).getStatusCode());

        // re-stubbing a method that already throws must use doThrow(...).when(...)
        doThrow(new AiUnavailableException(AiUnavailableException.Reason.FAILED, "x"))
                .when(router).generate(any(), any());
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> service.chat(userId, "q", null)).getStatusCode());

        verify(quota, times(2)).refund(userId);
    }

    @Test
    void blockedContentGetsTheFriendlyRefusalReply() {
        userOnPlan(UserPlan.FREE);
        when(quota.consume(userId)).thenReturn(1);
        when(router.generate(any(), any())).thenThrow(new AiProviderException(FailureKind.BLOCKED, "blocked"));
        ChatResponse r = service.chat(userId, "q", null);
        assertTrue(r.reply().startsWith("I can't help with that one"));
    }

    @Test
    void unknownUserMustLogInAgain() {
        when(users.findById(userId)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> service.chat(userId, "q", null)).getStatusCode());
    }
}
