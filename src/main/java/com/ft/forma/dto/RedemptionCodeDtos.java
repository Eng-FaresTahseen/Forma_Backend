package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.ft.forma.entity.subscription.RedemptionCode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/**
 * One-time Forma Pro redemption code API shapes (Milestone 2C-4B).
 *
 * The redeem request body is ONLY {@code {"code":"..."}}: no user id, role, plan, expiry or duration is read from it
 * (the user is CurrentUser.id(), the duration belongs to the stored code). No view except {@link CreatedCodeView}
 * contains the raw code, and nothing contains the stored hash.
 */
public final class RedemptionCodeDtos {
    private RedemptionCodeDtos() {}

    public static final int MIN_DURATION_DAYS = 1;
    public static final int MAX_DURATION_DAYS = 1095;
    public static final int LABEL_MAX = 120;
    public static final int CODE_INPUT_MAX = 64;

    // ------------------------------ requests ------------------------------

    /** ADMIN only. redeemBefore and label are optional. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateCodeRequest(
            @NotNull(message = "durationDays is required.")
            @Min(value = MIN_DURATION_DAYS, message = "durationDays must be between 1 and 1095.")
            @Max(value = MAX_DURATION_DAYS, message = "durationDays must be between 1 and 1095.") Integer durationDays,
            Instant redeemBefore,
            @Size(max = LABEL_MAX, message = "Keep the label under 120 characters.") String label
    ) {}

    /** Any signed-in user. The ONLY field is the code. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RedeemRequest(
            @NotBlank(message = "code is required.")
            @Size(max = CODE_INPUT_MAX, message = "That code is not valid.") String code
    ) {}

    // ------------------------------ views ------------------------------

    /** Admin list / detail / revoke. status = ACTIVE | EXPIRED (derived) | REDEEMED | REVOKED. */
    public record CodeView(UUID id, String label, int durationDays, Instant redeemBefore, String status,
                           Instant createdAt, UUID createdBy, Instant redeemedAt, UUID redeemedBy,
                           Instant revokedAt, UUID revokedBy) {
        public static CodeView from(RedemptionCode c, Instant now) {
            return new CodeView(c.getId(), c.getLabel(), c.getDurationDays(), c.getRedeemBefore(), c.displayStatus(now),
                    c.getCreatedAt(), c.getCreatedBy(), c.getRedeemedAt(), c.getRedeemedBy(),
                    c.getRevokedAt(), c.getRevokedBy());
        }
    }

    /** The create response: the ONLY place the raw code is ever returned. */
    public record CreatedCodeView(String code, CodeView details) {}

    public record RedeemResponse(String plan, Instant expiresAt, int grantedDays, boolean extended) {}
}
