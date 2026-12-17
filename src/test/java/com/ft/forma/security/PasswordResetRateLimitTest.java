package com.ft.forma.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

/** The public password-reset endpoints are limited per client address (the service adds per-account limits). */
class PasswordResetRateLimitTest {

    private MockHttpServletResponse post(RateLimitFilter filter, String uri, String ip) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRemoteAddr(ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void forgotPasswordIsLimitedToFivePerMinutePerAddress() throws Exception {
        RateLimitFilter filter = new RateLimitFilter();
        for (int i = 1; i <= 5; i++) {
            assertEquals(200, post(filter, "/api/auth/forgot-password", "10.0.0.1").getStatus(), "request " + i);
        }
        MockHttpServletResponse limited = post(filter, "/api/auth/forgot-password", "10.0.0.1");
        assertEquals(429, limited.getStatus());
        assertNotNull(limited.getHeader("Retry-After"));
        assertEquals(200, post(filter, "/api/auth/forgot-password", "10.0.0.2").getStatus());
    }

    @Test
    void resetPasswordIsLimitedToTenPerMinutePerAddress() throws Exception {
        RateLimitFilter filter = new RateLimitFilter();
        for (int i = 1; i <= 10; i++) {
            assertEquals(200, post(filter, "/api/auth/reset-password", "10.0.0.1").getStatus(), "request " + i);
        }
        assertEquals(429, post(filter, "/api/auth/reset-password", "10.0.0.1").getStatus());
    }

    @Test
    void theLimitsAreIndependentOfTheEmailVerificationOnes() throws Exception {
        RateLimitFilter filter = new RateLimitFilter();
        for (int i = 0; i < 6; i++) post(filter, "/api/auth/forgot-password", "10.0.0.1");
        assertEquals(200, post(filter, "/api/auth/resend-verification", "10.0.0.1").getStatus());
        assertEquals(200, post(filter, "/api/auth/verify-email", "10.0.0.1").getStatus());
    }
}
