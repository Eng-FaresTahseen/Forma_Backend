package com.ft.forma.service;

/** Plain-text cleaning for support subjects, messages and notes. */
final class SupportText {
    private SupportText() {}

    /**
     * Trims, refuses blank text, text longer than {@code max} (counted in Java chars, which is always >= the
     * database's character count) and control characters (NUL would make PostgreSQL fail with a 500;
     * newline, carriage return and tab are allowed). Nothing is HTML-escaped: the API stores and returns plain text.
     */
    static String clean(String raw, int max, String field) {
        if (raw == null) throw AdminAnalyticsService.bad(field + " is required.");
        String t = raw.strip();
        if (t.isEmpty()) throw AdminAnalyticsService.bad(field + " is required.");
        if (t.length() > max) throw AdminAnalyticsService.bad("Keep " + field + " under " + max + " characters.");
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t') {
                throw AdminAnalyticsService.bad(field + " contains unsupported characters.");
            }
        }
        return t;
    }
}
