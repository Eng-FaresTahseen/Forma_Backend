package com.ft.forma.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ft.forma.dto.AuthResponse;
import com.ft.forma.dto.LoginRequest;
import com.ft.forma.dto.SignupRequest;
import com.ft.forma.dto.UserDto;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Signup starts unverified, existing users stay verified, and login / JWT behave exactly as before. */
class AuthServiceEmailVerificationTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final EmailVerificationService verification = mock(EmailVerificationService.class);
    private final JwtService jwt = new JwtService(SECRET, 3_600_000);
    private final AuthService auth = new AuthService(users, tokens, encoder, jwt, verification);
    private final ObjectMapper json = new ObjectMapper();

    private static void setId(User u, UUID id) throws Exception {
        var f = User.class.getDeclaredField("id");
        f.setAccessible(true);
        f.set(u, id);
    }

    private void stubSignup() {
        when(users.existsByEmailIgnoreCase(any())).thenReturn(false);
        when(users.existsByPublicId(any())).thenReturn(false);
        when(encoder.encode(any())).thenReturn("hash");
        when(users.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            setId(u, UUID.randomUUID());
            return u;
        });
        when(tokens.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void newRegistrationStartsUnverified_evenIfTheBodyClaimsOtherwise() throws Exception {
        stubSignup();
        SignupRequest request = json.readValue(
                "{\"name\":\"Mallory\",\"email\":\"m@example.com\",\"password\":\"password123\","
                        + "\"emailVerified\":true,\"verified\":true,\"email_verified\":true,"
                        + "\"emailVerifiedAt\":\"2020-01-01T00:00:00Z\"}", SignupRequest.class);

        AuthResponse response = auth.register(request);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertFalse(saved.getValue().isEmailVerified());
        assertNull(saved.getValue().getEmailVerifiedAt());
        assertFalse(response.user().emailVerified());
        verify(verification).issueForNewUser(saved.getValue());
    }

    @Test
    void signupStillReturnsTheSameTokensAndUserShape() throws Exception {
        stubSignup();
        SignupRequest request = json.readValue(
                "{\"name\":\"Sam\",\"email\":\"Sam@Example.com\",\"password\":\"password123\"}", SignupRequest.class);

        AuthResponse response = auth.register(request);

        assertEquals("Bearer", response.tokenType());
        assertEquals(3600, response.expiresIn());
        assertNotNull(response.refreshToken());
        assertEquals(response.user().id(), jwt.extractUserId(response.accessToken()));
        assertEquals("sam@example.com", response.user().email());
    }

    @Test
    void signupSucceedsWhenTheVerificationEmailCouldNotBeSent() throws Exception {
        stubSignup();
        when(verification.issueForNewUser(any(User.class))).thenReturn(false);
        SignupRequest request = json.readValue(
                "{\"name\":\"Sam\",\"email\":\"sam@example.com\",\"password\":\"password123\"}", SignupRequest.class);

        AuthResponse response = auth.register(request);

        assertNotNull(response.accessToken());
        assertFalse(response.user().emailVerified());
    }

    @Test
    void existingUsersAreVerified_byDefaultOfTheEntity() throws Exception {
        User legacy = new User("ab12cd34", "Old", "hash", "old@example.com");
        setId(legacy, UUID.randomUUID());

        assertTrue(legacy.isEmailVerified());
        assertTrue(UserDto.from(legacy).emailVerified());
    }

    @Test
    void verifiedUserLogsInAsBefore_withAnUnchangedJwt() throws Exception {
        User legacy = new User("ab12cd34", "Old", "hash", "old@example.com");
        UUID id = UUID.randomUUID();
        setId(legacy, id);
        when(users.findByEmailIgnoreCase("old@example.com")).thenReturn(Optional.of(legacy));
        when(encoder.matches("password123", "hash")).thenReturn(true);
        when(tokens.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse response = auth.login(
                json.readValue("{\"email\":\"old@example.com\",\"password\":\"password123\"}", LoginRequest.class));

        assertEquals(id.toString(), jwt.extractUserId(response.accessToken()));
        assertTrue(response.user().emailVerified());
        verifyNoInteractions(verification);
    }

    @Test
    void unverifiedUserCanStillLogIn_theRestrictionIsOnTheProtectedRoutes() throws Exception {
        User fresh = new User("ab12cd34", "New", "hash", "new@example.com");
        UUID id = UUID.randomUUID();
        setId(fresh, id);
        fresh.requireEmailVerification();
        when(users.findByEmailIgnoreCase("new@example.com")).thenReturn(Optional.of(fresh));
        when(encoder.matches("password123", "hash")).thenReturn(true);
        when(tokens.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse response = auth.login(
                json.readValue("{\"email\":\"new@example.com\",\"password\":\"password123\"}", LoginRequest.class));

        assertEquals(id.toString(), jwt.extractUserId(response.accessToken()));
        assertFalse(response.user().emailVerified());
    }

    @Test
    void theEntityHasNoPublicSetterForTheVerificationFlag() {
        for (Method m : User.class.getMethods()) {
            String n = m.getName().toLowerCase();
            assertFalse(n.startsWith("set") && n.contains("verif"), "User must not expose " + m.getName());
        }
    }
}
