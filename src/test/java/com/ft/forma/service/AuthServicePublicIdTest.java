package com.ft.forma.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ft.forma.dto.SignupRequest;
import com.ft.forma.entity.identity.RefreshToken;
import com.ft.forma.entity.identity.User;
import com.ft.forma.repository.identity.RefreshTokenRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** New public IDs are exactly 8 ASCII digits whatever the JVM default Locale (an ar-EG machine printed Arabic-Indic digits). */
class AuthServicePublicIdTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("0123456789-0123456789-0123456789-0123456789".getBytes(StandardCharsets.UTF_8));

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AuthService auth = new AuthService(users, tokens, encoder, new JwtService(SECRET, 3_600_000),
            mock(EmailVerificationService.class));
    private final ObjectMapper json = new ObjectMapper();

    private static boolean isEightAsciiDigits(String id) {
        return id != null && id.length() == 8 && id.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    private List<String> register(int times) throws Exception {
        when(users.existsByEmailIgnoreCase(any())).thenReturn(false);
        when(encoder.encode(any())).thenReturn("hash");
        when(users.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            var f = User.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(u, UUID.randomUUID());
            return u;
        });
        when(tokens.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
        SignupRequest request = json.readValue(
                "{\"name\":\"Sam\",\"email\":\"sam@example.com\",\"password\":\"password123\"}", SignupRequest.class);
        for (int i = 0; i < times; i++) auth.register(request);
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users, times(times)).save(saved.capture());
        return saved.getAllValues().stream().map(User::getPublicId).toList();
    }

    @Test
    void publicIdIsEightAsciiDigitsEvenWhenTheDefaultLocaleIsArabicEgypt() throws Exception {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"));
            for (String id : register(300)) {
                assertTrue(isEightAsciiDigits(id), "publicId was: " + id);
            }
        } finally {
            Locale.setDefault(original);
        }
        assertEquals(original, Locale.getDefault());
    }

    @Test
    void publicIdKeepsLeadingZerosAndTheCollisionRetryStillWorks() throws Exception {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"));
            when(users.existsByPublicId(any())).thenReturn(true, true, false);   // two collisions, then free

            List<String> ids = register(1);

            verify(users, times(3)).existsByPublicId(any());
            assertTrue(isEightAsciiDigits(ids.get(0)), ids.get(0));
        } finally {
            Locale.setDefault(original);
        }
    }
}
