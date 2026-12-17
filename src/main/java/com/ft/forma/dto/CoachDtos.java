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
        TEXT, AUTO, WORKOUT_PLAN, NUTRITION_PLAN, FOOD_ANALYSIS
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
     *  - responseType: TEXT (legacy plain text), AUTO (AI chooses text and/or plan widgets),
     *    WORKOUT_PLAN or NUTRITION_PLAN;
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
     * reply + what is left of today's allowance (plan = "FREE" or "PRO").
     * reply, plan, remaining and dailyLimit are the original fields and never change meaning.
     * New: conversationId / messageId (null when nothing was saved), type (the discriminator),
     * data and ordered blocks. For AUTO responses, blocks preserve the sequence of messages and
     * workout/nutrition widgets. reply remains a readable plain-text fallback for older app versions.
     */
    public record ChatResponse(
            String reply,
            String plan,
            int remaining,
            int dailyLimit,
            UUID conversationId,
            UUID messageId,
            ResponseType type,
            CoachData data,
            boolean flagged,
            List<com.ft.forma.dto.StructuredDtos.ChatContentBlock> blocks
    ) {
        public ChatResponse {
            blocks = blocks == null ? List.of() : List.copyOf(blocks);
        }
        /** Backward-compatible original four-field answer. */
        public ChatResponse(String reply, String plan, int remaining, int dailyLimit) {
            this(reply, plan, remaining, dailyLimit, null, null, ResponseType.TEXT, null, false, List.of());
        }

        /** Backward-compatible structured response constructor. */
        public ChatResponse(String reply, String plan, int remaining, int dailyLimit,
                            UUID conversationId, UUID messageId, ResponseType type, CoachData data) {
            this(reply, plan, remaining, dailyLimit, conversationId, messageId, type, data, false, List.of());
        }

        /** Backward-compatible response including the original safety flag. */
        public ChatResponse(String reply, String plan, int remaining, int dailyLimit,
                            UUID conversationId, UUID messageId, ResponseType type, CoachData data,
                            boolean flagged) {
            this(reply, plan, remaining, dailyLimit, conversationId, messageId, type, data, flagged, List.of());
        }
    }

    /**
     * GET /api/coach/usage: the daily message numbers (unchanged) plus, since 3C-2E, {@code monthly}: the caller's CURRENT
     * calendar-month AI token allowance. {@code monthly} is null only when it could not be computed (never breaks the rest).
     */
    public record UsageResponse(String plan, int remaining, int dailyLimit, TokenUsageSummary tokens, MonthlyUsage monthly) {
        /** The 3B-1 four-field shape (no monthly block). */
        public UsageResponse(String plan, int remaining, int dailyLimit, TokenUsageSummary tokens) {
            this(plan, remaining, dailyLimit, tokens, null);
        }

        /** The original three-field shape (tokens omitted). */
        public UsageResponse(String plan, int remaining, int dailyLimit) {
            this(plan, remaining, dailyLimit, null, null);
        }
    }

    /**
     * 3C-2E: the caller's own monthly AI allowance. Token numbers only: never money, prices, provider data or other users.
     * {@code tokenUsagePercent} = totalTokens / monthlyTokenLimit x 100, clamped to 0..100 (0 when there is no limit).
     * {@code remainingTokens} = max(0, limit - totalTokens), null when there is no usable entitlement.
     * {@code quotaExhausted} = the token allowance OR the plan's internal monthly budget is used up (the budget itself is
     * never shown). {@code features}: COACH / WORKOUT_PLAN / NUTRITION_PLAN / FOOD_IMAGE -> DISABLED | LIMITED | ENABLED.
     */
    public record MonthlyUsage(
            String planCode,
            String planDisplayName,
            java.time.Instant periodStart,
            java.time.Instant periodEnd,
            long inputTokens,
            long outputTokens,
            long totalTokens,
            Long monthlyTokenLimit,
            Long remainingTokens,
            double tokenUsagePercent,
            boolean tokensExhausted,
            boolean quotaExhausted,
            java.util.Map<String, String> features
    ) {}

    /**
     * 3B-1: the caller's own provider-reported token totals for the same period as the daily
     * message allowance (today in coach.quota-timezone). Informational only: remaining/dailyLimit
     * are still MESSAGE counts, and nothing here is a token quota or a percentage. Totals include
     * every AI feature and every provider attempt (retries/fallbacks) with ACTUAL usage;
     * attempts without a complete provider-reported count are only counted in
     * {@code attemptsWithoutActualUsage}, never estimated.
     */
    public record TokenUsageSummary(
            String period,
            java.time.Instant periodStart,
            java.time.Instant periodEnd,
            long inputTokens,
            long outputTokens,
            long totalTokens,
            long attemptsWithActualUsage,
            long attemptsWithoutActualUsage
    ) {}

    /** GET /api/coach/status. false = this plan has no coach, or no provider is configured for it. */
    public record CoachStatusResponse(boolean available, String plan) {}
}
