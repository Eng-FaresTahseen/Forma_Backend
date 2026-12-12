package com.ft.forma.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Generation, normalisation and hashing of Forma Pro redemption codes (Milestone 2C-4B).
 *
 * Format: {@code FORMA-XXXX-XXXX-XXXX-XXXX}: 16 characters of Crockford base32 (no I, L, O, U) = 80 bits from a
 * {@link SecureRandom}. 32 symbols and nextInt(32) give a uniform draw with no modulo bias.
 *
 * Normalisation (applied to user input and, identically, to generated codes before hashing): trim, upper-case, drop
 * hyphens and whitespace, drop an optional leading "FORMA" prefix, map the look-alikes O->0 and I/L->1, then require
 * exactly 16 alphabet characters. Anything else is "malformed" (null).
 *
 * Hash: SHA-256 (hex, 64 chars) of {@code "forma-pro-code-v1:" + canonical16}. A plain unsalted hash is adequate
 * here because the input is 80 random bits (not a human-chosen secret), so offline guessing is infeasible; no
 * secret/pepper is needed and no new configuration exists. The raw code and the hash are never logged.
 */
final class RedemptionCodes {
    private RedemptionCodes() {}

    static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    static final int LENGTH = 16;
    static final String PREFIX = "FORMA";
    private static final String HASH_DOMAIN = "forma-pro-code-v1:";

    /** 16 random canonical characters. */
    static String generate(SecureRandom random) {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    /** {@code FORMA-XXXX-XXXX-XXXX-XXXX} from the canonical 16 characters. */
    static String format(String canonical16) {
        return PREFIX + "-" + canonical16.substring(0, 4) + "-" + canonical16.substring(4, 8) + "-"
                + canonical16.substring(8, 12) + "-" + canonical16.substring(12, 16);
    }

    /** Canonical 16 characters, or null when the input cannot be a code. */
    static String normalize(String input) {
        if (input == null) return null;
        String upper = input.strip().toUpperCase(Locale.ROOT);
        if (upper.length() > 64) return null;
        StringBuilder sb = new StringBuilder(upper.length());
        for (int i = 0; i < upper.length(); i++) {
            char c = upper.charAt(i);
            if (c == '-' || Character.isWhitespace(c)) continue;
            sb.append(c);
        }
        String s = sb.toString();
        // Generated bodies never contain 'O' (not in the alphabet), so a leading FORMA is never part of a body.
        if (s.length() == PREFIX.length() + LENGTH && s.startsWith(PREFIX)) s = s.substring(PREFIX.length());
        if (s.length() != LENGTH) return null;
        StringBuilder out = new StringBuilder(LENGTH);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 'O') c = '0';
            else if (c == 'I' || c == 'L') c = '1';
            if (ALPHABET.indexOf(c) < 0) return null;
            out.append(c);
        }
        return out.toString();
    }

    /** Lower-case hex SHA-256 of the domain-separated canonical code. */
    static String hash(String canonical16) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest((HASH_DOMAIN + canonical16).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e); // cannot happen on a standard JRE
        }
    }
}
