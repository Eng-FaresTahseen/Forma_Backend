package com.ft.forma.security;

import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The reset routes must work without a JWT, and a stale token of an unverified account must not turn them into a 403. */
class PasswordResetAccessTest {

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

    @Test
    void routesAreReachableWithoutAnyToken() throws Exception {
        for (String uri : new String[]{"/api/auth/forgot-password", "/api/auth/reset-password"}) {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("POST", uri), response, chain);
            assertNotNull(chain.getRequest(), uri);
            assertEquals(200, response.getStatus(), uri);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
    }

    @Test
    void anUnverifiedAccountsStaleTokenDoesNotBlockThem() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        when(verification.isEmailVerified(userId)).thenReturn(false);
        for (String uri : new String[]{"/api/auth/forgot-password", "/api/auth/reset-password"}) {
            SecurityContextHolder.clearContext();
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            request.addHeader("Authorization", "Bearer " + jwt.generateToken(userId.toString()));
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertNotNull(chain.getRequest(), uri);
            assertEquals(200, response.getStatus(), uri);
        }
    }

    @Test
    void lookalikePathsAreStillBlockedForUnverifiedAccounts() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        when(verification.isEmailVerified(userId)).thenReturn(false);
        for (String uri : new String[]{"/api/auth/forgot-password/extra", "/api/auth/reset-password/", "/api/auth/reset"}) {
            SecurityContextHolder.clearContext();
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            request.addHeader("Authorization", "Bearer " + jwt.generateToken(userId.toString()));
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(403, response.getStatus(), uri);
        }
    }
}
