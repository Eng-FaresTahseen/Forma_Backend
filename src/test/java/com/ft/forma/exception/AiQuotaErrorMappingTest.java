package com.ft.forma.exception;

import com.ft.forma.dto.ErrorResponse;
import com.ft.forma.service.AiQuotaException;
import com.ft.forma.service.AiQuotaException.Reason;
import com.ft.forma.service.AiQuotaUsageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 3C-2E: one stable error format for every AI endpoint (Coach, plans, food analysis). */
class AiQuotaErrorMappingTest {

    @SuppressWarnings("unchecked")
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(mock(ObjectProvider.class));

    private ResponseEntity<ErrorResponse> map(Reason r) {
        return handler.handleAiQuota(new AiQuotaException(r, "internal detail provider=groq price=0.1"));
    }

    @Test
    void featureDisabledIs403WithStableCode() {
        var r = map(Reason.FEATURE_DISABLED);
        assertEquals(403, r.getStatusCode().value());
        assertEquals("AI_FEATURE_DISABLED", r.getBody().getCode());
        assertEquals("AI_FEATURE_DISABLED", map(Reason.PLAN_NOT_ENTITLED).getBody().getCode());
    }

    @Test
    void tokenAndCostExhaustionShareOneCodeAndNeverMentionMoneyOrProviders() {
        for (Reason reason : new Reason[]{Reason.TOKENS_EXHAUSTED, Reason.COST_EXHAUSTED}) {
            var r = map(reason);
            assertEquals(429, r.getStatusCode().value());
            assertEquals("AI_QUOTA_EXHAUSTED", r.getBody().getCode());
            String m = r.getBody().getMessage().toLowerCase();
            assertFalse(m.contains("groq") || m.contains("price") || m.contains("usd") || m.contains("$") || m.contains("internal"));
        }
    }

    @Test
    void internalReasonsBecomeAGeneric503WithoutLeakingTheMessage() {
        for (Reason reason : new Reason[]{Reason.COST_UNKNOWN, Reason.UNKNOWN_FEATURE, Reason.INVALID_REQUEST}) {
            var r = map(reason);
            assertEquals(503, r.getStatusCode().value());
            assertEquals("AI_UNAVAILABLE", r.getBody().getCode());
            assertFalse(r.getBody().getMessage().contains("provider"));
        }
        assertEquals(401, map(Reason.USER_NOT_FOUND).getStatusCode().value());
    }

    @Test
    void usageLookupFailureNeverBreaksTheRefusal() {
        @SuppressWarnings("unchecked")
        ObjectProvider<AiQuotaUsageService> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenThrow(new IllegalStateException("x"));
        var r = new GlobalExceptionHandler(p).handleAiQuota(new AiQuotaException(Reason.TOKENS_EXHAUSTED, "x"));
        assertEquals(429, r.getStatusCode().value());
        assertNull(r.getBody().getUsage());
    }
}
