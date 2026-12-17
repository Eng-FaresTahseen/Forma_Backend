package com.ft.forma.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ft.forma.controller.AuthController;
import com.ft.forma.dto.PasswordResetDtos;
import com.ft.forma.entity.identity.PasswordResetChallenge;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.PasswordResetChallengeRepository;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.lang.reflect.Parameter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Code expiry and resend cooldown are two different things, everywhere. */
class PasswordResetExpirationTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final String EMAIL = "sam@example.com";

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordResetChallengeRepository challenges = mock(PasswordResetChallengeRepository.class);
    private final EmailService email = mock(EmailService.class);

    private PasswordResetService service(long ttlMinutes) {
        User user = new User("12345678", "Sam", "hash", EMAIL);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
        when(challenges.findByUserId(any())).thenReturn(Optional.empty());
        return new PasswordResetService(users, challenges, mock(RefreshTokenRepository.class), email,
                mock(PasswordEncoder.class), "test-pepper", ttlMinutes, 5, 60, 5, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void assertStoredAndMailed(long ttlMinutes, String wording) {
        service(ttlMinutes).requestReset(EMAIL);

        ArgumentCaptor<PasswordResetChallenge> row = ArgumentCaptor.forClass(PasswordResetChallenge.class);
        verify(challenges).save(row.capture());
        assertEquals(NOW.plus(Duration.ofMinutes(ttlMinutes)), row.getValue().getExpiresAt());

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(email).send(eq(EMAIL), anyString(), body.capture());
        assertTrue(body.getValue().contains("It expires in " + wording + " and"), body.getValue());
    }

    @Test
    void theDefaultsAreFifteenMinutesAndSixtySeconds() throws IOException {
        String properties = Files.readString(Path.of("src/main/resources/application.properties"));
        assertTrue(properties.contains("password.reset.ttl-minutes=${PASSWORD_RESET_TTL_MINUTES:15}"));
        assertTrue(properties.contains(
                "password.reset.resend-cooldown-seconds=${PASSWORD_RESET_RESEND_COOLDOWN_SECONDS:60}"));

        String annotated = Arrays.stream(PasswordResetService.class.getConstructors()[0].getParameters())
                .map((Parameter p) -> p.getAnnotation(Value.class))
                .filter(v -> v != null)
                .map(Value::value)
                .collect(Collectors.joining(" "));
        assertTrue(annotated.contains("${password.reset.ttl-minutes:15}"));
        assertTrue(annotated.contains("${password.reset.resend-cooldown-seconds:60}"));
    }

    @Test
    void fifteenMinutesIsStoredAndMailed() {
        assertStoredAndMailed(15, "15 minutes");
    }

    @Test
    void aCustomLifetimeIsStoredAndMailed() {
        assertStoredAndMailed(42, "42 minutes");
    }

    @Test
    void oneMinuteIsSingular() {
        assertStoredAndMailed(1, "1 minute");
    }

    @Test
    void theResponseNamesExpiryAndCooldownSeparately() throws Exception {
        AuthController controller = new AuthController(
                mock(AuthService.class), mock(EmailVerificationService.class), service(15));
        var request = new PasswordResetDtos.ForgotPasswordRequest();
        request.setEmail(EMAIL);

        var body = controller.forgotPassword(request).getBody();

        assertEquals(900, body.expiresInSeconds());
        assertEquals(60, body.resendAfterSeconds());
        assertEquals(60, body.resendCooldownSeconds());
        var json = new ObjectMapper().valueToTree(body);
        assertEquals(900, json.get("expiresInSeconds").asLong());
        assertEquals(60, json.get("resendAfterSeconds").asLong());
    }
}
