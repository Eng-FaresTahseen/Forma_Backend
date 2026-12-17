package com.ft.forma.service;

import com.ft.forma.dto.AuthResponse;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Deliberately not transactional: the token is verified without holding a database connection, and a lost registration
 * race can be retried in a fresh transaction.
 */
@Service
public class GoogleSignInService {

    private final GoogleTokenVerifier verifier;
    private final AuthService authService;

    public GoogleSignInService(GoogleTokenVerifier verifier, AuthService authService) {
        this.verifier = verifier;
        this.authService = authService;
    }

    public AuthResponse signIn(String idToken) {
        GoogleIdentity identity = verifier.verify(idToken);
        try {
            return authService.signInWithGoogle(identity);
        } catch (DataIntegrityViolationException race) {
            // Another request inserted the same sub, email or public id first. The second look resolves which:
            // same sub = sign in, same email only = 409, public id collision = new id.
            return authService.signInWithGoogle(identity);
        }
    }
}
