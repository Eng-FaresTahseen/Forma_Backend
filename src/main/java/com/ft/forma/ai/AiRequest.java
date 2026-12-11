package com.ft.forma.ai;

import java.util.List;

/**
 * A vendor-neutral generation request. The business layer builds this; adapters turn it into
 * HTTP. Milestone 2 can extend it (images, structured-output schema) without touching callers
 * of the existing fields.
 *
 * @param thinkingLevel "" = model default (only Gemini uses it)
 */
public record AiRequest(
        String systemPrompt,
        List<AiMessage> messages,
        int maxOutputTokens,
        String thinkingLevel,
        AiCapability capability
) {
    public AiRequest {
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        messages = messages == null ? List.of() : List.copyOf(messages);
        thinkingLevel = thinkingLevel == null ? "" : thinkingLevel.trim();
        capability = capability == null ? AiCapability.TEXT : capability;
        if (maxOutputTokens < 1) throw new IllegalArgumentException("maxOutputTokens");
    }
}
