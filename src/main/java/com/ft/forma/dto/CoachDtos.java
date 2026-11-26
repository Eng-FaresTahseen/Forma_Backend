package com.ft.forma.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class CoachDtos {

    private CoachDtos() {}

    public record ChatRequest(@NotBlank @Size(max = 2000) String message) {}

    public record ChatResponse(String reply) {}
}
