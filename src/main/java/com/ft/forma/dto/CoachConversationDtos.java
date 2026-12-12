package com.ft.forma.dto;

import com.ft.forma.dto.CoachDtos.ResponseType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Requests and answers of /api/coach/conversations. Entities are never serialised directly. */
public final class CoachConversationDtos {

    private CoachConversationDtos() {}

    /** The body may be left out entirely; title is optional (it defaults to the first message). */
    public record CreateConversationRequest(@Size(max = 120) String title) {}

    public record SendMessageRequest(
            @NotBlank @Size(max = 2000) String message,
            ResponseType responseType,
            @Size(max = 64) String clientMessageId
    ) {}

    public record ConversationDto(
            UUID id,
            String title,
            boolean archived,
            boolean hasSummary,
            int messageCount,
            Instant createdAt,
            Instant updatedAt
    ) {}

    /** role is "user" or "coach"; seq is the stable order inside the conversation. */
    public record MessageDto(
            UUID id,
            long seq,
            String role,
            ResponseType type,
            String content,
            CoachData data,
            Instant createdAt
    ) {}

    /** messages are oldest-first. hasMore: older messages exist; pass nextBefore as "before" to get them. */
    public record MessagePageDto(List<MessageDto> messages, boolean hasMore, Long nextBefore) {}
}
