package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class GroupDtos {

    private GroupDtos() {}

    public record CrewDto(
            String id,
            String name,
            String joinCode,
            int memberCount,
            @JsonProperty("isOwner") boolean isOwner
    ) {}

    public record CreateCrewRequest(@NotBlank @Size(min = 2, max = 40) String name) {}

    public record JoinRequest(@NotBlank @Size(max = 16) String joinCode) {}

    public record EntryDto(
            int rank,
            String userId,
            String name,
            int points,
            @JsonProperty("isYou") boolean isYou
    ) {}

    public record ChallengeDto(String title, int done, int goal) {}

    /** GET /api/groups/{id}/search-user?publicId=... */
    public record UserSearchDto(
            String userId,
            String publicId,
            String name,
            @JsonProperty("isMember") boolean isMember
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LeaderboardDto(List<EntryDto> entries, ChallengeDto challenge) {}
}
