package com.ft.forma.service;

public interface GoogleTokenVerifier {

    /** Returns the identity only for a fully verified token; otherwise throws {@link GoogleSignInException}. */
    GoogleIdentity verify(String idToken);
}
