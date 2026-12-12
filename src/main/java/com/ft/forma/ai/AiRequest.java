package com.ft.forma.ai;

import java.util.List;

/**
 * A vendor-neutral generation request. The business layer builds this; adapters turn it into
 * HTTP.
 *
 * Images (Milestone 2B): {@code images} are attached to the LAST user message. A request with
 * images must have capability VISION, and a VISION request must carry at least one image -
 * the constructor enforces both so an image can never be silently dropped or sent to the
 * text route.
 *
 * @param thinkingLevel "" = model default (only Gemini uses it)
 */
public record AiRequest(
        String systemPrompt,
        List<AiMessage> messages,
        int maxOutputTokens,
        String thinkingLevel,
        AiCapability capability,
        List<ImageInput> images
) {
    /** Providers accept few images per call (Groq: 5). One user action sends one. */
    public static final int MAX_IMAGES = 5;

    public AiRequest {
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        messages = messages == null ? List.of() : List.copyOf(messages);
        thinkingLevel = thinkingLevel == null ? "" : thinkingLevel.trim();
        capability = capability == null ? AiCapability.TEXT : capability;
        images = images == null ? List.of() : List.copyOf(images);
        if (maxOutputTokens < 1) throw new IllegalArgumentException("maxOutputTokens");
        if (images.size() > MAX_IMAGES) throw new IllegalArgumentException("too many images");
        if (!images.isEmpty() && capability != AiCapability.VISION) {
            throw new IllegalArgumentException("images require capability VISION");
        }
        if (capability == AiCapability.VISION && images.isEmpty()) {
            throw new IllegalArgumentException("VISION capability requires an image");
        }
        if (!images.isEmpty() && lastUserIndex(messages) < 0) {
            throw new IllegalArgumentException("images need a user message to attach to");
        }
    }

    /** The original text-only shape; every existing caller keeps compiling. */
    public AiRequest(String systemPrompt, List<AiMessage> messages, int maxOutputTokens,
                     String thinkingLevel, AiCapability capability) {
        this(systemPrompt, messages, maxOutputTokens, thinkingLevel, capability, List.of());
    }

    /** A vision request: the images ride on the last user message. */
    public static AiRequest withImages(String systemPrompt, List<AiMessage> messages, int maxOutputTokens,
                                       String thinkingLevel, List<ImageInput> images) {
        return new AiRequest(systemPrompt, messages, maxOutputTokens, thinkingLevel, AiCapability.VISION, images);
    }

    public boolean hasImages() { return !images.isEmpty(); }

    /** Index of the message the images belong to, or -1. Adapters use this. */
    public int imageMessageIndex() { return hasImages() ? lastUserIndex(messages) : -1; }

    private static int lastUserIndex(List<AiMessage> msgs) {
        for (int i = msgs.size() - 1; i >= 0; i--) {
            if (msgs.get(i).role() == AiMessage.Role.USER) return i;
        }
        return -1;
    }
}
