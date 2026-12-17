package com.ft.forma.service;

import com.ft.forma.dto.AuthResponse;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GoogleSignInServiceTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));
    private static final GoogleIdentity SAM = new GoogleIdentity("google-sub-1", "Sam@Example.com", "Sam Ali");

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final GoogleTokenVerifier verifier = mock(GoogleTokenVerifier.class);
    private final JwtService jwt = new JwtService(SECRET, 3_600_000);
    private final AuthService auth = new AuthService(users, tokens, mock(PasswordEncoder.class), jwt,
            mock(EmailVerificationService.class));
    private final GoogleSignInService google = new GoogleSignInService(verifier, auth);

    private static User withId(User user) {
        try {
            Field f = User.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(user, UUID.randomUUID());
            return user;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static User linked() {
        User user = withId(new User("12345678", "Sam", null, "sam@example.com"));
        user.linkGoogleSubject("google-sub-1");
        return user;
    }

    private void verified() {
        when(verifier.verify("token")).thenReturn(SAM);
    }

    private void savesNewUsers() {
        when(users.saveAndFlush(any(User.class))).thenAnswer(inv -> withId(inv.getArgument(0)));
    }

    private void assertTokensFor(AuthResponse response, User user) {
        assertEquals(user.getId().toString(), jwt.extractUserId(response.accessToken()));
        assertNotNull(response.refreshToken());
        assertEquals("Bearer", response.tokenType());
        assertEquals(3600, response.expiresIn());
        assertEquals(90L * 24 * 3600, response.refreshExpiresIn());
        ArgumentCaptor<RefreshToken> stored = ArgumentCaptor.forClass(RefreshToken.class);
        verify(tokens).save(stored.capture());
        assertSame(user, stored.getValue().getUser());
        assertNotEquals(response.refreshToken(), stored.getValue().getTokenHash());

        // The stored token works with the existing refresh lifecycle.
        when(tokens.findByTokenHash(stored.getValue().getTokenHash())).thenReturn(Optional.of(stored.getValue()));
        assertNotNull(auth.refresh(response.refreshToken()).accessToken());
        assertTrue(stored.getValue().isRevoked());
    }

    @Test
    void anExistingGoogleAccountSignsIn() {
        verified();
        User user = linked();
        when(users.findByGoogleSubject("google-sub-1")).thenReturn(Optional.of(user));

        AuthResponse response = google.signIn("token");

        verify(users, never()).saveAndFlush(any());
        assertTokensFor(response, user);
    }

    @Test
    void aNewAccountIsAVerifiedFreeUserWithoutPassword() {
        verified();
        savesNewUsers();

        AuthResponse response = google.signIn("token");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        User user = saved.getValue();
        assertEquals("sam@example.com", user.getEmail());
        assertEquals("google-sub-1", user.getGoogleSubject());
        assertEquals(UserRole.USER, user.getRole());
        assertEquals(UserPlan.FREE, user.getEffectivePlan());
        assertFalse(user.hasStoredPaidPlan());
        assertTrue(user.isEmailVerified());
        assertNull(user.getPasswordHash());
        assertTrue(response.user().emailVerified());
        assertTokensFor(response, user);
    }

    @Test
    void anExistingAccountWithTheSameEmailIsNeverLinked() {
        verified();
        when(users.existsByEmailIgnoreCase("sam@example.com")).thenReturn(true);

        GoogleSignInException ex = assertThrows(GoogleSignInException.class, () -> google.signIn("token"));

        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("GOOGLE_ACCOUNT_CONFLICT", ex.code());
        verify(users, never()).saveAndFlush(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void aRefusedTokenTouchesNothing() {
        when(verifier.verify("bad")).thenThrow(GoogleSignInException.invalidToken());

        assertThrows(GoogleSignInException.class, () -> google.signIn("bad"));

        verifyNoInteractions(users, tokens);
    }

    @Test
    void losingTheRegistrationRaceSignsInToTheWinner() {
        verified();
        User winner = linked();
        when(users.findByGoogleSubject("google-sub-1")).thenReturn(Optional.empty(), Optional.of(winner));
        when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("google_sub"));

        AuthResponse response = google.signIn("token");

        verify(users, times(1)).saveAndFlush(any());
        assertTokensFor(response, winner);
    }

    @Test
    void theWinnerCommittingBetweenTheTwoLookupsIsNotAConflict() {
        verified();
        User winner = linked();
        when(users.findByGoogleSubject("google-sub-1")).thenReturn(Optional.empty(), Optional.of(winner));
        when(users.existsByEmailIgnoreCase("sam@example.com")).thenReturn(true);

        assertTokensFor(google.signIn("token"), winner);
    }

    @Test
    void theGoogleSubjectIsUniqueInTheEntityAndTheMigration() throws Exception {
        Column column = User.class.getDeclaredField("googleSubject").getAnnotation(Column.class);
        assertTrue(column.unique());
        assertEquals("google_sub", column.name());

        String sql = Files.readString(Path.of("db/migrations/024_google_sign_in.sql"));
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS google_sub"));
        assertTrue(sql.contains("CREATE UNIQUE INDEX uk_users_google_sub ON users (google_sub)"));
    }
}
