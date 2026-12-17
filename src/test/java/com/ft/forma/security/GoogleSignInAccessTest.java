package com.ft.forma.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ft.forma.dto.GoogleSignInRequest;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GoogleSignInAccessTest {

    private static final String URI = "/api/auth/google";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theRouteIsPublic() throws Exception {
        String security = Files.readString(Path.of("src/main/java/com/ft/forma/config/SecurityConfig.java"));
        String permitAll = security.substring(security.indexOf("HttpMethod.POST"), security.indexOf(".permitAll()"));
        assertTrue(permitAll.contains("\"" + URI + "\""));
    }

    @Test
    void anUnverifiedAccountsStaleTokenDoesNotBlockIt() throws Exception {
        JwtService jwt = new JwtService(Base64.getEncoder().encodeToString(
                "0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8)), 3_600_000);
        UserRoleResolver roles = mock(UserRoleResolver.class);
        UserVerificationResolver verification = mock(UserVerificationResolver.class);
        UUID id = UUID.randomUUID();
        when(roles.resolve(id)).thenReturn(Optional.of(UserRole.USER));
        when(verification.isEmailVerified(id)).thenReturn(false);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", URI);
        request.addHeader("Authorization", "Bearer " + jwt.generateToken(id.toString()));
        MockHttpServletResponse response = new MockHttpServletResponse();

        new JwtAuthenticationFilter(jwt, roles, verification).doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }

    @Test
    void itIsLimitedToTenPerMinutePerAddress() throws Exception {
        RateLimitFilter filter = new RateLimitFilter();
        for (int i = 1; i <= 11; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", URI);
            request.setRemoteAddr("10.0.0.1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(i <= 10 ? 200 : 429, response.getStatus(), "request " + i);
        }
    }

    @Test
    void privilegeFieldsInTheRequestAreIgnored() throws Exception {
        GoogleSignInRequest request = new ObjectMapper().readValue(
                "{\"idToken\":\"t\",\"role\":\"ADMIN\",\"plan\":\"MAX\",\"email\":\"a@b.co\",\"userId\":\"1\"}",
                GoogleSignInRequest.class);
        assertEquals("t", request.getIdToken());
        assertEquals(List.of("idToken"),
                Arrays.stream(GoogleSignInRequest.class.getDeclaredFields()).map(Field::getName).toList());
    }
}
