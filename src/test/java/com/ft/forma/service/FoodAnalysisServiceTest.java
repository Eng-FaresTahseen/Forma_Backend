package com.ft.forma.service;

import com.ft.forma.ai.*;
import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.dto.FoodAnalysisDtos.FoodAnalysisResponse;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.logic.ImageValidator;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** FoodAnalysisService with every collaborator mocked: ordering of checks, quota charge/refund, error mapping. */
class FoodAnalysisServiceTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F'};
    private static final String GOOD = """
            {"summary":"Apple","items":[{"name":"Apple","portionAmount":180,"portionUnit":"g","caloriesKcal":95,
             "proteinG":0.5,"carbsG":25,"fatG":0.3}],"assumptions":["Medium apple"],"uncertainties":["Exact weight"]}
            """;

    private final UUID userId = UUID.randomUUID();
    private final UserRepository users = mock(UserRepository.class);
    private final ImageQuotaService quota = mock(ImageQuotaService.class);
    private final AiRouter router = mock(AiRouter.class);
    private final FoodAnalysisService service =
            new FoodAnalysisService(users, quota, new ImageValidator(3_000_000), router, 2000, 1);

    private void plan(UserPlan plan, int limit) {
        User u = mock(User.class);
        when(u.getEffectivePlan()).thenReturn(plan);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(quota.dailyLimit(plan)).thenReturn(limit);
        when(router.hasConfiguredProvider(plan, AiCapability.VISION)).thenReturn(true);
        when(quota.reserve(userId, plan)).thenReturn(true);
        when(quota.status(userId, plan)).thenReturn(new ImageQuotaService.Status(1, limit - 1, limit));
    }

    private static AiResponse reply(String text) {
        return new AiResponse(text, AiProviderType.GEMINI, "m", 1, 1, 5);
    }

    private ResponseStatusException failure(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run);
    }

    @Test
    void freeIsDeniedBeforeAnythingElseAndChargesNothing() {
        plan(UserPlan.FREE, 0);
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatusCode());
        verify(quota, never()).reserve(any(), any());
        verify(router, never()).generate(any(), any());
    }

    @Test
    void anInvalidImageIsRejectedWithoutChargingQuota() {
        plan(UserPlan.PREMIUM, 5);
        var e = failure(() -> service.analyze(userId, "not an image".getBytes(), "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        var mismatch = failure(() -> service.analyze(userId, JPEG, "image/png", "a.png", null));
        assertEquals(HttpStatus.BAD_REQUEST, mismatch.getStatusCode());
        verify(quota, never()).reserve(any(), any());
        verify(router, never()).generate(any(), any());
    }

    @Test
    void noVisionModelConfiguredIs503AndChargesNothing() {
        plan(UserPlan.PREMIUM, 5);
        when(router.hasConfiguredProvider(UserPlan.PREMIUM, AiCapability.VISION)).thenReturn(false);
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatusCode());
        verify(quota, never()).reserve(any(), any());
    }

    @Test
    void anExhaustedQuotaIs429NoProviderCallAndNoRefund() {
        plan(UserPlan.PREMIUM, 5);
        when(quota.reserve(userId, UserPlan.PREMIUM)).thenReturn(false);
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.getStatusCode());
        verify(router, never()).generate(any(), any());
        verify(quota, never()).refund(any());
    }

    @Test
    void premiumSuccessChargesOnceUsesAVisionRequestAndReturnsTheImageQuota() {
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenReturn(reply(GOOD));

        FoodAnalysisResponse r = service.analyze(userId, JPEG, "image/jpeg", "meal.jpg", "lunch");
        assertEquals(ResponseType.FOOD_ANALYSIS, r.type());
        assertEquals("PREMIUM", r.plan());
        assertEquals(4, r.remaining());
        assertEquals(5, r.dailyLimit());
        assertEquals(95, r.data().totals().caloriesKcal());
        assertTrue(r.data().isEstimate());
        assertTrue(r.reply().contains("not a measurement"));

        var req = ArgumentCaptor.forClass(AiRequest.class);
        var ctx = ArgumentCaptor.forClass(AiRouter.CallContext.class);
        verify(router, times(1)).generate(ctx.capture(), req.capture());
        assertEquals(AiCapability.VISION, req.getValue().capability());
        assertEquals(1, req.getValue().images().size());
        assertEquals("FOOD_IMAGE_ANALYSIS", ctx.getValue().feature());
        assertEquals(UserPlan.PREMIUM, ctx.getValue().plan());
        assertFalse(req.getValue().toString().contains("/9j/"), "no base64 in the request's string form");
        verify(quota, times(1)).reserve(userId, UserPlan.PREMIUM);
        verify(quota, never()).refund(any());
    }

    @Test
    void aProviderFailureRefundsExactlyOnce() {
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenThrow(new AiUnavailableException(AiUnavailableException.Reason.FAILED, "x"));
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.BAD_GATEWAY, e.getStatusCode());
        verify(quota, times(1)).refund(userId);
    }

    @Test
    void busyAndNotConfiguredAre503AndRefund() {
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenThrow(new AiUnavailableException(AiUnavailableException.Reason.BUSY, "x"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null)).getStatusCode());
        verify(quota, times(1)).refund(userId);
    }

    @Test
    void aContentRefusalIs422AndRefunds() {
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenThrow(new AiProviderException(FailureKind.BLOCKED, "blocked"));
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        verify(quota, times(1)).refund(userId);
    }

    @Test
    void aRepairIsTextOnlyCostsNoExtraQuotaAndSucceeds() {
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenReturn(reply("sorry, here is prose"), reply(GOOD));

        FoodAnalysisResponse r = service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null);
        assertEquals(1, r.data().items().size());

        var req = ArgumentCaptor.forClass(AiRequest.class);
        verify(router, times(2)).generate(any(), req.capture());
        assertEquals(AiCapability.VISION, req.getAllValues().get(0).capability());
        assertEquals(AiCapability.TEXT, req.getAllValues().get(1).capability());
        assertTrue(req.getAllValues().get(1).images().isEmpty(), "the repair must not re-send the photo");
        verify(quota, times(1)).reserve(userId, UserPlan.PREMIUM);
        verify(quota, never()).refund(any());
    }

    @Test
    void anAnswerThatStaysInvalidIs502AndRefundsOnce() {
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenReturn(reply("nope"));
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null));
        assertEquals(HttpStatus.BAD_GATEWAY, e.getStatusCode());
        verify(router, times(2)).generate(any(), any()); // first try + one repair
        verify(quota, times(1)).refund(userId);
    }

    @Test
    void aTooLongNoteIs400AndChargesNothing() {
        plan(UserPlan.PREMIUM, 5);
        var e = failure(() -> service.analyze(userId, JPEG, "image/jpeg", "a.jpg", "x".repeat(301)));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        verify(quota, never()).reserve(any(), any());
    }

    @Test
    void theUsersPlanComesFromTheDatabaseOnly() {
        // analyze() has no plan parameter at all: the only source is User.getEffectivePlan().
        plan(UserPlan.PREMIUM, 5);
        when(router.generate(any(), any())).thenReturn(reply(GOOD));
        service.analyze(userId, JPEG, "image/jpeg", "a.jpg", null);
        verify(users, atLeastOnce()).findById(userId);
    }
}
