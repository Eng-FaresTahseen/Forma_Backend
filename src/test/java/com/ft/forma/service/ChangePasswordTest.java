package com.ft.forma.service;

import com.ft.forma.dto.AuthResponse;
import com.ft.forma.dto.ChangePasswordRequest;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChangePasswordTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));

    private final UUID userId = UUID.randomUUID();
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final AuthService auth = new AuthService(users, tokens, encoder, new JwtService(SECRET, 3_600_000),
            mock(EmailVerificationService.class));

    private User user(String password) throws Exception {
        User u = new User("12345678", "A", password == null ? null : encoder.encode(password), "a@example.com");
        var id = User.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(u, userId);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        return u;
    }

    private String refusal(String current, String next) {
        return assertThrows(PasswordChangeException.class,
                () -> auth.changePassword(userId, current, next)).code();
    }

    @Test
    void successRevokesOldSessionsAndIssuesANewPair() throws Exception {
        User u = user("old-password");
        RefreshToken other = mock(RefreshToken.class);
        when(tokens.findAllByUser_IdAndRevokedAtIsNull(userId)).thenReturn(List.of(other));

        AuthResponse r = auth.changePassword(userId, "old-password", "new-password");

        assertTrue(encoder.matches("new-password", u.getPasswordHash()));
        verify(users).lockById(userId);
        var order = inOrder(other, tokens);
        order.verify(other).revoke();
        order.verify(tokens).save(any(RefreshToken.class));
        assertNotNull(r.accessToken());
        assertNotNull(r.refreshToken());
    }

    @Test
    void wrongOrUnchangedPasswordChangesNothing() throws Exception {
        User u = user("old-password");
        String hash = u.getPasswordHash();
        assertEquals("CURRENT_PASSWORD_INCORRECT", refusal("nope-nope", "new-password"));
        assertEquals("PASSWORD_UNCHANGED", refusal("old-password", "old-password"));
        assertEquals(hash, u.getPasswordHash());
        verifyNoInteractions(tokens);
    }

    @Test
    void aGoogleOnlyAccountCannotCreateAPasswordHere() throws Exception {
        User u = user(null);
        assertEquals("PASSWORD_NOT_SET", refusal("", "new-password"));
        assertNull(u.getPasswordHash());
        verifyNoInteractions(tokens);
    }

    @Test
    void aWeakNewPasswordFailsValidation() {
        ChangePasswordRequest r = new ChangePasswordRequest();
        r.setCurrentPassword("old-password");
        r.setNewPassword("short");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertFalse(factory.getValidator().validate(r).isEmpty());
        }
    }

    @Test
    void theRouteNeedsAuthentication() throws Exception {
        String security = Files.readString(Path.of("src/main/java/com/ft/forma/config/SecurityConfig.java"));
        String filter = Files.readString(Path.of("src/main/java/com/ft/forma/security/JwtAuthenticationFilter.java"));
        assertFalse(security.contains("change-password"), "must fall under anyRequest().authenticated()");
        assertFalse(filter.contains("change-password"), "must stay closed to unverified accounts");
    }
}
