package com.ft.forma.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.auth.oauth2.GooglePublicKeysManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The real Google verification code with a locally generated key in place of Google's: no network. */
class GoogleApiTokenVerifierTest {

    private static final String WEB = "web.apps.googleusercontent.com";
    private static final String IOS = "ios.apps.googleusercontent.com";

    private static KeyPair google;
    private static KeyPair attacker;

    @BeforeAll
    static void keys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        google = generator.generateKeyPair();
        attacker = generator.generateKeyPair();
    }

    private static GoogleApiTokenVerifier verifier() throws Exception {
        GooglePublicKeysManager keys = mock(GooglePublicKeysManager.class);
        when(keys.getPublicKeys()).thenReturn(List.of(google.getPublic()));
        return new GoogleApiTokenVerifier(
                new GoogleIdTokenVerifier.Builder(keys).setAudience(List.of(WEB, IOS)).build());
    }

    private static Map<String, Object> claims() {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("iss", "https://accounts.google.com");
        c.put("aud", WEB);
        c.put("sub", "google-sub-1");
        c.put("email", "sam@example.com");
        c.put("email_verified", true);
        c.put("name", "Sam Ali");
        c.put("iat", now);
        c.put("exp", now + 3600);
        return c;
    }

    /** Flat claims of strings, numbers and booleans only. */
    private static String token(Map<String, Object> claims, KeyPair key) throws Exception {
        String json = claims.entrySet().stream()
                .map(e -> "\"" + e.getKey() + "\":"
                        + (e.getValue() instanceof String s ? "\"" + s + "\"" : e.getValue().toString()))
                .collect(Collectors.joining(",", "{", "}"));
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String input = b64.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "." + b64.encodeToString(json.getBytes(StandardCharsets.UTF_8));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key.getPrivate());
        signature.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + b64.encodeToString(signature.sign());
    }

    private static void assertRefused(String token) throws Exception {
        GoogleApiTokenVerifier verifier = verifier();
        GoogleSignInException ex = assertThrows(GoogleSignInException.class, () -> verifier.verify(token));
        assertEquals("GOOGLE_TOKEN_INVALID", ex.code());
        assertEquals(HttpStatus.UNAUTHORIZED, ex.status());
    }

    private static void assertRefused(String claim, Object value) throws Exception {
        Map<String, Object> c = claims();
        if (value == null) c.remove(claim);
        else c.put(claim, value);
        assertRefused(token(c, google));
    }

    @Test
    void aValidTokenYieldsTheIdentity_forEveryConfiguredClient() throws Exception {
        assertEquals(new GoogleIdentity("google-sub-1", "sam@example.com", "Sam Ali"),
                verifier().verify(token(claims(), google)));
        Map<String, Object> ios = claims();
        ios.put("aud", IOS);
        assertEquals("google-sub-1", verifier().verify(token(ios, google)).subject());
    }

    @Test
    void badSignatureOrMalformedTokenIsRefused() throws Exception {
        assertRefused(token(claims(), attacker));
        assertRefused("not-a-jwt");
        assertRefused("a.b.c");
    }

    @Test
    void wrongAudienceIsRefused() throws Exception {
        assertRefused("aud", "someone-else.apps.googleusercontent.com");
    }

    @Test
    void wrongIssuerIsRefused() throws Exception {
        assertRefused("iss", "https://evil.example.com");
    }

    @Test
    void expiredTokenIsRefused() throws Exception {
        assertRefused("exp", Instant.now().getEpochSecond() - 3600);
    }

    @Test
    void missingSubjectOrEmailIsRefused() throws Exception {
        assertRefused("sub", null);
        assertRefused("sub", "");
        assertRefused("email", null);
        assertRefused("email", "");
    }

    @Test
    void unverifiedEmailIsRefused() throws Exception {
        assertRefused("email_verified", false);
        assertRefused("email_verified", null);
    }

    @Test
    void keyDownloadFailureIs503NotABadToken() throws Exception {
        GooglePublicKeysManager keys = mock(GooglePublicKeysManager.class);
        when(keys.getPublicKeys()).thenThrow(new IOException("offline"));
        var verifier = new GoogleApiTokenVerifier(
                new GoogleIdTokenVerifier.Builder(keys).setAudience(List.of(WEB)).build());
        String token = token(claims(), google);
        GoogleSignInException ex = assertThrows(GoogleSignInException.class, () -> verifier.verify(token));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.status());
    }

    @Test
    void noConfiguredClientIdMeansUnavailable() {
        GoogleSignInException ex = assertThrows(GoogleSignInException.class,
                () -> new GoogleApiTokenVerifier(" , ").verify("x.y.z"));
        assertEquals("GOOGLE_SIGN_IN_UNAVAILABLE", ex.code());
        assertEquals(List.of(WEB, IOS), GoogleApiTokenVerifier.parseClientIds(" " + WEB + " , " + IOS + ",, "));
    }
}
