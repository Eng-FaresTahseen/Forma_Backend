package com.ft.forma.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SignatureException;
import java.util.Arrays;
import java.util.List;

/**
 * Verifies Google ID tokens with Google's library: signature (against Google's published keys, cached by the library),
 * issuer, expiry and audience. On top of that: non-empty sub and email, and email_verified == true. The token and its
 * claims are never logged.
 */
@Component
public class GoogleApiTokenVerifier implements GoogleTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleApiTokenVerifier.class);

    /** Null when no client ID is configured: every sign-in is then refused with 503. */
    private final GoogleIdTokenVerifier verifier;

    @Autowired
    public GoogleApiTokenVerifier(@Value("${google.oauth.client-ids:}") String clientIds) {
        this(build(parseClientIds(clientIds)));
    }

    /** Tests: a verifier with local keys. */
    GoogleApiTokenVerifier(GoogleIdTokenVerifier verifier) {
        this.verifier = verifier;
    }

    static List<String> parseClientIds(String raw) {
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static GoogleIdTokenVerifier build(List<String> audiences) {
        if (audiences.isEmpty()) {
            return null;
        }
        return new GoogleIdTokenVerifier.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance())
                .setAudience(audiences)
                .build();
    }

    @Override
    public GoogleIdentity verify(String idToken) {
        if (verifier == null) {
            throw GoogleSignInException.unavailable();
        }

        // Parsing is separate so that a malformed token (401) is not confused with a key download failure (503).
        GoogleIdToken token;
        try {
            token = GoogleIdToken.parse(GsonFactory.getDefaultInstance(), idToken);
        } catch (IOException | RuntimeException ex) {
            throw GoogleSignInException.invalidToken();
        }

        try {
            if (!verifier.verify(token)) {
                throw GoogleSignInException.invalidToken();
            }
        } catch (GoogleSignInException ex) {
            throw ex;
        } catch (SignatureException | RuntimeException ex) {
            throw GoogleSignInException.invalidToken();
        } catch (IOException | GeneralSecurityException ex) {
            log.warn("Google token verification unavailable ({}).", ex.getClass().getSimpleName());
            throw GoogleSignInException.unavailable();
        }

        GoogleIdToken.Payload payload = token.getPayload();
        String subject = payload.getSubject();
        String email = payload.getEmail();
        if (subject == null || subject.isBlank() || subject.length() > 255
                || email == null || email.isBlank() || email.length() > 255
                || !Boolean.TRUE.equals(payload.getEmailVerified())) {
            throw GoogleSignInException.invalidToken();
        }
        return new GoogleIdentity(subject, email, displayName(payload.get("name"), email));
    }

    /** users.name is required: fall back to the part of the email before "@". */
    private static String displayName(Object claim, String email) {
        String name = claim instanceof String s ? s.trim() : "";
        if (name.isEmpty()) {
            name = email.split("@", 2)[0];
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }
}
