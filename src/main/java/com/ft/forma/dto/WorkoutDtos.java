package com.ft.forma.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class WorkoutDtos {

    private WorkoutDtos() {}

    // ---- plan (responses) -------------------------------------------------

    public record PlanSetDto(int setNumber, int reps, double weightKg) {}

    public record PlanExerciseDto(
            String id,
            String exerciseName,
            int exerciseOrder,
            List<PlanSetDto> sets
    ) {}

    /** dayNumber: 0 = Saturday ... 6 = Friday. */
    public record PlanDayDto(int dayNumber, String name, List<PlanExerciseDto> exercises) {}

    public record PlanDto(String name, List<PlanDayDto> days) {}

    // ---- plan (requests) --------------------------------------------------

    public record SetInput(
            @NotNull @Min(1) @Max(1000) Integer reps,
            @NotNull @DecimalMin("0") @DecimalMax("1000") Double weightKg
    ) {}

    public record AddExerciseRequest(
            @NotBlank @Size(max = 100) String exerciseName,
            @NotNull @Min(0) @Max(6) Integer day,
            @Valid @NotNull @Size(max = 30) List<SetInput> sets
    ) {}

    /** Both fields are optional: move to another day and/or replace the sets. */
    public record UpdateExerciseRequest(
            @Min(0) @Max(6) Integer day,
            @Valid @Size(max = 30) List<SetInput> sets
    ) {}

    public record ReorderRequest(@NotNull @NotEmpty List<String> entryIds) {}

    public record AlternativeDto(String exerciseName, String note, Integer matchPercent) {}

    // ---- logs -------------------------------------------------------------

    public record LoggedExerciseInput(
            @NotBlank @Size(max = 100) String exerciseName,
            @Valid @NotNull @Size(max = 50) List<LoggedSetInput> sets
    ) {}

    /** reps 0 is accepted (and ignored) so one odd set can never lose a whole session. */
    public record LoggedSetInput(
            @NotNull @Min(0) @Max(1000) Integer reps,
            @NotNull @DecimalMin("0") @DecimalMax("1000") Double weightKg
    ) {}

    public record SessionLogRequest(
            @NotBlank @Size(max = 100) String workoutDayName,
            @NotNull Instant performedAt,
            LocalDate date,
            @Min(0) @Max(86400) Integer durationSeconds,
            @Valid @NotEmpty @Size(max = 60) List<LoggedExerciseInput> exercises
    ) {}

    public record LogResultDto(
            double volumeKg,
            int sets,
            int durationSeconds,
            List<String> newPrs,
            int streakDays
    ) {}

    // ---- stats ------------------------------------------------------------

    /** completedDaysThisWeek uses the API numbering (0 = Saturday ... 6 = Friday). */
    public record StatsDto(
            int streakDays,
            int totalWorkouts,
            List<Integer> completedDaysThisWeek,
            String lastWorkoutDate
    ) {}
}
