package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ft.forma.entity.faq.FaqCategory;
import com.ft.forma.entity.faq.FaqEntry;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/**
 * FAQ API shapes (Milestone 2C-4B). Plain text: clients must render question/answer as text, not HTML.
 * Request bodies carry no user id or role; unknown JSON properties are ignored.
 */
public final class FaqDtos {
    private FaqDtos() {}

    public static final int QUESTION_MAX = 300;
    public static final int ANSWER_MAX = 4000;
    public static final int ORDER_MAX = 100_000;

    // ------------------------------ requests (ADMIN only) ------------------------------

    /** displayOrder defaults to 0 and active to true when omitted. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateFaqRequest(
            @NotBlank(message = "question is required.")
            @Size(max = QUESTION_MAX, message = "Keep the question under 300 characters.") String question,
            @NotBlank(message = "answer is required.")
            @Size(max = ANSWER_MAX, message = "Keep the answer under 4000 characters.") String answer,
            @NotNull(message = "category is required.") FaqCategory category,
            @Min(value = 0, message = "displayOrder must be between 0 and 100000.")
            @Max(value = ORDER_MAX, message = "displayOrder must be between 0 and 100000.") Integer displayOrder,
            Boolean active
    ) {}

    /** Full replacement of the editable fields; the active flag has its own route. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateFaqRequest(
            @NotBlank(message = "question is required.")
            @Size(max = QUESTION_MAX, message = "Keep the question under 300 characters.") String question,
            @NotBlank(message = "answer is required.")
            @Size(max = ANSWER_MAX, message = "Keep the answer under 4000 characters.") String answer,
            @NotNull(message = "category is required.") FaqCategory category,
            @NotNull(message = "displayOrder is required.")
            @Min(value = 0, message = "displayOrder must be between 0 and 100000.")
            @Max(value = ORDER_MAX, message = "displayOrder must be between 0 and 100000.") Integer displayOrder
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SetActiveRequest(@NotNull(message = "active is required.") Boolean active) {}

    // ------------------------------ views ------------------------------

    /** What a signed-in user sees: active entries only, no admin identity, no timestamps, no flag. */
    public record FaqView(UUID id, String question, String answer, FaqCategory category, int displayOrder) {
        public static FaqView from(FaqEntry f) {
            return new FaqView(f.getId(), f.getQuestion(), f.getAnswer(), f.getCategory(), f.getDisplayOrder());
        }
    }

    public record AdminFaqView(UUID id, String question, String answer, FaqCategory category, int displayOrder,
                               boolean active, Instant createdAt, Instant updatedAt, UUID createdBy, UUID updatedBy) {
        public static AdminFaqView from(FaqEntry f) {
            return new AdminFaqView(f.getId(), f.getQuestion(), f.getAnswer(), f.getCategory(), f.getDisplayOrder(),
                    f.isActive(), f.getCreatedAt(), f.getUpdatedAt(), f.getCreatedBy(), f.getUpdatedBy());
        }
    }
}
