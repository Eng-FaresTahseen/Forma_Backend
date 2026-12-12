package com.ft.forma.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public final class CoachDtos {

    private CoachDtos() {}

    /**
     * What kind of answer the app wants and what kind it got (the "type" discriminator).
     * FOOD_ANALYSIS is produced only by POST /api/coach/food-analysis (Milestone 2B); asking for it
     * through /chat or a conversation is refused with 400 because that needs an image.
     */
    public enum ResponseType {
        TEXT, WORKOUT_PLAN, NUTRITION_PLAN, FOOD_ANALYSIS
    }

    /** One earlier message of the conversation. role is "user" or "coach". */
    public record ChatTurn(
            @NotBlank @Pattern(regexp = "user|coach") String role,
            @NotBlank @Size(max = 2000) String text
    ) {}

    /**
     * message = the new question. history = the last messages of this chat (optional, kept on the
     * phone; used only when conversationId is absent).
     *
     * Optional since Milestone 2A (all may be left out, the old request still works):
     *  - conversationId: continue a saved conversation (the server then ignores history);
     *  - responseType: TEXT (default), WORKOUT_PLAN or NUTRITION_PLAN;
     *  - clientMessageId: any unique string (a UUID) so a retried request is never saved twice.
     */
    public record ChatRequest(
            @NotBlank @Size(max = 2000) String message,
            @Valid @Size(max = 20) List<ChatTurn> history,
            UUID conversationId,
            ResponseType responseType,
            @Size(max = 64) String clientMessageId
    ) {}

    /**
     * reply + what is left of today's allowance (plan = "FREE" or "PREMIUM").
     * reply, plan, remaining and dailyLimit are the original fields and never change meaning.
     * New: conversationId / messageId (null when nothing was saved), type (the discriminator) and
     * data (null for TEXT, otherwise the structured payload that matches type). For structured
     * answers reply holds a readable plain-text version, so old app versions still show something useful.
     */
    public record ChatResponse(
            String reply,
            String plan,
            int remaining,
            int dailyLimit,
            UUID conversationId,
            UUID messageId,
            ResponseType type,
            CoachData data
    ) {
        /** The original four-field answer (a plain TEXT reply that was not saved). */
        public ChatResponse(String reply, String plan, int remaining, int dailyLimit) {
            this(reply, plan, remaining, dailyLimit, null, null, ResponseType.TEXT, null);
        }
    }

    /** GET /api/coach/usage: the same numbers without sending a message. */
    public record UsageResponse(String plan, int remaining, int dailyLimit) {}
}
