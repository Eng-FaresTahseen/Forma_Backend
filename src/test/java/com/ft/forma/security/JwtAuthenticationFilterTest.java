package com.ft.forma.security;

import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * The filter that decides who a caller is and which authority they get. No Spring context, no database:
 * the role lookup is a Mockito fake. Tokens are real (signed with a throw-away test secret).
 */
class JwtAuthenticationFilterTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));

    private final JwtService jwt = new JwtService(SECRET, 3_600_000);
    private final UserRoleResolver roles = mock(UserRoleResolver.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, roles);
    private final UUID userId = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletResponse call(String authorization) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/me");
        if (authorization != null) request.addHeader("Authorization", authorization);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private Set<String> authorities() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(a, "expected an authenticated request");
        return a.getAuthorities().stream().map(Object::toString).collect(Collectors.toSet());
    }

    @Test
    void tokenWithoutRoleClaimGetsTheRoleStoredInTheDatabase_user() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        call("Bearer " + jwt.generateToken(userId.toString()));
        assertEquals(Set.of("ROLE_USER"), authorities());
        assertEquals(userId.toString(), SecurityContextHolder.getContext().getAuthentication().getPrincipal());
    }

    @Test
    void oldTokenOfAnAccountPromotedLaterBecomesAdminWithoutANewToken() throws Exception {
        String oldToken = jwt.generateToken(userId.toString());
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.ADMIN));
        call("Bearer " + oldToken);
        assertEquals(Set.of("ROLE_ADMIN"), authorities());
    }

    @Test
    void demotionAppliesToTheVeryNextRequestWithTheSameToken() throws Exception {
        String token = jwt.generateToken(userId.toString());
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.ADMIN));
        call("Bearer " + token);
        assertEquals(Set.of("ROLE_ADMIN"), authorities());

        SecurityContextHolder.clearContext();
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        call("Bearer " + token);
        assertEquals(Set.of("ROLE_USER"), authorities());
    }

    @Test
    void roleSentByTheClientIsNeverUsed() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.of(UserRole.USER));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/admin/me");
        request.addHeader("Authorization", "Bearer " + jwt.generateToken(userId.toString()));
        request.addHeader("X-Role", "ADMIN");
        request.addHeader("X-User-Role", "ROLE_ADMIN");
        request.setParameter("role", "ADMIN");
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertEquals(Set.of("ROLE_USER"), authorities());
    }

    @Test
    void tokenOfADeletedAccountIsNotAuthenticated() throws Exception {
        when(roles.resolve(userId)).thenReturn(Optional.empty());
        call("Bearer " + jwt.generateToken(userId.toString()));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void missingGarbageAndNonUuidSubjectsStayUnauthenticatedAndNeverTouchTheDatabase() throws Exception {
        call(null);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        call("Bearer not-a-jwt");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        call("Bearer " + jwt.generateToken("not-a-uuid"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(roles);
    }

    @Test
    void databaseOutageFailsClosedWith503AndDoesNotContinueTheChain() throws Exception {
        when(roles.resolve(userId)).thenThrow(new QueryTimeoutException("db down"));
        MockHttpServletResponse response = call("Bearer " + jwt.generateToken(userId.toString()));
        assertEquals(503, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"status\":503"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
