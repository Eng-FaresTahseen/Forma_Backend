package com.ft.forma.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ft.forma.dto.SignupRequest;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Signup can only ever create a plain USER, and role has no way in through any request body. */
class AuthServiceRoleTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AuthService auth = new AuthService(users, tokens, encoder, new JwtService(SECRET, 3_600_000),
            mock(EmailVerificationService.class));

    @Test
    void signupCreatesAUserOnTheFreePlan_evenIfTheBodyAskedForAdmin() throws Exception {
        // A hostile body: unknown fields are ignored by SignupRequest (@JsonIgnoreProperties).
        SignupRequest request = new ObjectMapper().readValue(
                "{\"name\":\"Mallory\",\"email\":\"m@example.com\",\"password\":\"password123\","
                        + "\"role\":\"ADMIN\",\"roles\":[\"ADMIN\"],\"admin\":true,"
                        + "\"subscriptionPlan\":\"PREMIUM\",\"subscriptionExpiresAt\":\"2099-01-01T00:00:00Z\"}",
                SignupRequest.class);

        when(users.existsByEmailIgnoreCase(any())).thenReturn(false);
        when(users.existsByPublicId(any())).thenReturn(false);
        when(encoder.encode(any())).thenReturn("hash");
        when(users.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            var id = User.class.getDeclaredField("id");
            id.setAccessible(true);
            id.set(u, UUID.randomUUID());
            return u;
        });
        when(tokens.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        auth.register(request);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertEquals(UserRole.USER, saved.getValue().getRole());
        assertEquals(UserPlan.FREE, saved.getValue().getEffectivePlan());
    }

    @Test
    void aNewUserObjectIsAUserAndTheEntityHasNoRoleSetter() {
        User u = new User("12345678", "A", "hash", "a@example.com");
        assertEquals(UserRole.USER, u.getRole());
        for (Method m : User.class.getMethods()) {
            String n = m.getName().toLowerCase();
            assertFalse(n.startsWith("set") && (n.contains("role") || n.contains("subscription")),
                    "User must not expose a public setter for " + m.getName());
        }
    }

    @Test
    void unknownStoredRoleValuesNeverBecomeAdmin() {
        assertEquals(UserRole.ADMIN, UserRole.fromStored("ADMIN"));
        assertEquals(UserRole.USER, UserRole.fromStored("admin"));
        assertEquals(UserRole.USER, UserRole.fromStored("SUPERADMIN"));
        assertEquals(UserRole.USER, UserRole.fromStored(""));
        assertEquals(UserRole.USER, UserRole.fromStored(null));
        assertEquals("ROLE_ADMIN", UserRole.ADMIN.authority());
        assertEquals("ROLE_USER", UserRole.USER.authority());
    }
}
