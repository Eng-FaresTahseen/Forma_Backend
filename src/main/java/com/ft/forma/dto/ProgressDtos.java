package com.ft.forma.dto;

import com.ft.forma.entity.identity.enums.GoalEnum;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class ProgressDtos {

    private ProgressDtos() {}

    public record WeightEntryDto(Instant date, double kg) {}

    public record LiftSessionDto(Instant date, double kg, int reps) {}

    public record LiftDto(String name, List<LiftSessionDto> sessions) {}

    public record ProgressDto(
            GoalEnum goal,
            Double targetWeightKg,
            List<WeightEntryDto> weights,
            List<Double> volumeThisWeek,
            List<Double> volumePrevWeek,
            int plannedSessions,
            int completedSessions,
            List<LiftDto> lifts,
            double caloriesTarget,
            List<Double> caloriesLast7,
            double proteinTarget,
            List<Double> proteinLast7,
            double waterGoalL,
            List<Double> waterLast7
    ) {}

    public record WeightRequest(
            @NotNull LocalDate date,
            @NotNull @DecimalMin("20") @DecimalMax("500") Double kg
    ) {}
}
