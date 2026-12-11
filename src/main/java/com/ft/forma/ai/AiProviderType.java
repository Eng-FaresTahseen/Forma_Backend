package com.ft.forma.ai;

import java.util.Locale;
import java.util.Optional;

/** The AI vendors the backend can talk to. */
public enum AiProviderType {
    GROQ, OPENROUTER, GEMINI;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<AiProviderType> parse(String raw) {
        if (raw == null) return Optional.empty();
        String s = raw.trim().toUpperCase(Locale.ROOT);
        for (AiProviderType t : values()) {
            if (t.name().equals(s)) return Optional.of(t);
        }
        return Optional.empty();
    }
}
