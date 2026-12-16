package com.ft.forma.security;

import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unverified accounts cannot reach protected routes; verified accounts see no change. Same style as
 * JwtAuthenticationFilterTest: no Spring context, no database, real signed tokens.
 */
class EmailVerificationAccessTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));

    private final JwtService jwt = new JwtService(SECRET, 3_600_000);
    private final UserRoleResolver roles = mock(UserRoleResolver.class);
    private final UserVerificationResolver verification = mock(UserVerificationResolver.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, roles, verification);
    private final UUID userId = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static final class Result {
        final MockHttpServletResponse response;
        final MockFilterChain chain;
        Result(MockHttpServletResponse response, MockFilterChain chain) { this.response = response; this.chain = chain; }
        boolean reachedTheApplication() { return chain.getRequest() != null; }
    }

    private Result call(MockHttpServletRequest request) throws Exception {
        request.addHeader("Authorization", "Bearer " + jwt.generateToken(userId.toString()));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response, chain);
    }

    private Result call(String method, String uri) throws Exception {
        return call(new MockHttpServletRequest(method, uri));
    }

    private void account(boolean verified) {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        when(verification.isEmailVerified(userId)).thenReturn(verified);
    }

    @Test
    void unverifiedAccountIsBlockedOnProtectedRoutesWith403AndAStableCode() throws Exception {
        account(false);
        for (String[] route : new String[][]{
                {"GET", "/api/workouts/plan"}, {"POST", "/api/coach/chat"}, {"GET", "/api/profile"},
                {"POST", "/api/support/tickets"}, {"GET", "/api/admin/me"}, {"GET", "/api/subscription"}}) {
            Result result = call(route[0], route[1]);
            assertEquals(403, result.response.getStatus(), route[1]);
            assertTrue(result.response.getContentAsString().contains("\"code\":\"EMAIL_NOT_VERIFIED\""), route[1]);
            assertTrue(result.response.getContentAsString().contains("\"status\":403"));
            assertFalse(result.reachedTheApplication(), route[1] + " must not reach the controller");
        }
    }

    @Test
    void unverifiedAccountCanStillUseTheAuthRoutesItNeeds() throws Exception {
        account(false);
        for (String[] route : new String[][]{
                {"GET", "/api/auth/me"}, {"POST", "/api/auth/logout"}, {"POST", "/api/auth/refresh"},
                {"POST", "/api/auth/verify-email"}, {"POST", "/api/auth/resend-verification"},
                {"POST", "/api/auth/login"}, {"POST", "/api/auth/signup"}}) {
            Result result = call(route[0], route[1]);
            assertTrue(result.reachedTheApplication(), route[1]);
            assertEquals(200, result.response.getStatus(), route[1]);
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void verifiedAccountIsUnaffected_sameAuthoritiesSamePrincipal() throws Exception {
        account(true);

        Result result = call("GET", "/api/workouts/plan");

        assertTrue(result.reachedTheApplication());
        assertEquals(200, result.response.getStatus());
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertEquals(userId.toString(), auth.getPrincipal());
        assertEquals("ROLE_USER", auth.getAuthorities().iterator().next().toString());
    }

    @Test
    void verifyingTakesEffectOnTheVeryNextRequestWithTheSameToken() throws Exception {
        String token = jwt.generateToken(userId.toString());
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        when(verification.isEmailVerified(userId)).thenReturn(false);

        MockHttpServletRequest before = new MockHttpServletRequest("GET", "/api/workouts/plan");
        before.addHeader("Authorization", "Bearer " + token);
        MockFilterChain blockedChain = new MockFilterChain();
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(before, blocked, blockedChain);
        assertEquals(403, blocked.getStatus());

        when(verification.isEmailVerified(userId)).thenReturn(true);
        SecurityContextHolder.clearContext();
        MockHttpServletRequest after = new MockHttpServletRequest("GET", "/api/workouts/plan");
        after.addHeader("Authorization", "Bearer " + token);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(after, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
    }

    @Test
    void verificationCannotBeBypassedByRequestFieldsHeadersOrPathTricks() throws Exception {
        account(false);

        MockHttpServletRequest hostile = new MockHttpServletRequest("GET", "/api/workouts/plan");
        hostile.addHeader("X-Email-Verified", "true");
        hostile.addHeader("X-Verified", "true");
        hostile.setParameter("emailVerified", "true");
        hostile.setParameter("verified", "true");
        hostile.setContent("{\"emailVerified\":true}".getBytes(StandardCharsets.UTF_8));
        assertEquals(403, call(hostile).response.getStatus());

        for (String uri : new String[]{
                "/api/auth/me/", "/api/auth/../workouts/plan", "/api/auth/me/../../coach/chat",
                "/api/auth", "/api/authx", "/api/auth/verify-email/extra", "//api/workouts/plan"}) {
            SecurityContextHolder.clearContext();
            Result result = call("GET", uri);
            assertEquals(403, result.response.getStatus(), uri);
            assertFalse(result.reachedTheApplication(), uri);
        }
    }

    @Test
    void databaseOutageWhileCheckingVerificationFailsClosedWith503() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        when(verification.isEmailVerified(userId)).thenThrow(new QueryTimeoutException("db down"));

        Result result = call("GET", "/api/workouts/plan");

        assertEquals(503, result.response.getStatus());
        assertFalse(result.reachedTheApplication());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void callersWithoutAVerificationResolverKeepTheOldBehaviour() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        JwtAuthenticationFilter legacy = new JwtAuthenticationFilter(jwt, roles);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/workouts/plan");
        request.addHeader("Authorization", "Bearer " + jwt.generateToken(userId.toString()));
        MockFilterChain chain = new MockFilterChain();
        legacy.doFilter(request, new MockHttpServletResponse(), chain);

        assertNotNull(chain.getRequest());
    }

    @Test
    void requestsWithoutATokenAreNotTouchedByTheVerificationCheck() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/workouts/plan"), new MockHttpServletResponse(), chain);

        assertNotNull(chain.getRequest());          // the security chain answers 401 later
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(verification);
    }
}
