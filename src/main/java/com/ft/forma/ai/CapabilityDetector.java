package com.ft.forma.ai;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Decides whether a model can read images. Names change often, so this is a heuristic plus an
 * explicit override list (AI_VISION_MODELS="provider:model,..."). Everything is TEXT-capable.
 */
public final class CapabilityDetector {

    private final Set<String> forcedVision = new HashSet<>();

    public CapabilityDetector(Set<String> extraVisionModelIds) {
        if (extraVisionModelIds != null) {
            for (String s : extraVisionModelIds) {
                if (s != null && !s.isBlank()) forcedVision.add(s.trim().toLowerCase(Locale.ROOT));
            }
        }
    }

    public boolean supportsVision(AiProviderType provider, String model) {
        String m = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (forcedVision.contains(provider.id() + ":" + m)) return true;
        if (m.contains("embedding") || m.contains("tts") || m.contains("whisper") || m.contains("guard")) {
            return false;
        }
        return switch (provider) {
            case GEMINI -> m.startsWith("gemini") || m.startsWith("gemma-3");
            case GROQ -> m.contains("llama-4") || m.contains("vision");
            case OPENROUTER -> m.contains("vision") || m.contains("llama-4") || m.contains("-vl")
                    || m.contains("gemini") || m.contains("gpt-4o") || m.contains("claude")
                    || m.contains("pixtral") || m.contains("gemma-3");
        };
    }
}
