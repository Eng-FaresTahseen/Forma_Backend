package com.ft.forma.service;

/** What a verified Google ID token says about its owner. Built only by a {@link GoogleTokenVerifier}. */
public record GoogleIdentity(String subject, String email, String name) {}
