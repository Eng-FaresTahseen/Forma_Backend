package com.ft.forma.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class CoachDtos {

    private CoachDtos() {}

    /** One earlier message of the conversation. role is "user" or "coach". */
    public record ChatTurn(
            @NotBlank @Pattern(regexp = "user|coach") String role,
            @NotBlank @Size(max = 2000) String text
    ) {}

    /**
     * message = the new question. history = the last messages of this chat
     * (optional, kept on the phone; the server stays stateless).
     */
    public record ChatRequest(
            @NotBlank @Size(max = 2000) String message,
            @Valid @Size(max = 20) List<ChatTurn> history
    ) {}

    /** reply + what is left of today's allowance (plan = "FREE" or "PREMIUM"). */
    public record ChatResponse(String reply, String plan, int remaining, int dailyLimit) {}

    /** GET /api/coach/usage: the same numbers without sending a message. */
    public record UsageResponse(String plan, int remaining, int dailyLimit) {}
}
