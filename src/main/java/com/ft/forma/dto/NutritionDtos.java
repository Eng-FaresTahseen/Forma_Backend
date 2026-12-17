package com.ft.forma.dto;

import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.nutrition.NutritionLog;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public final class NutritionDtos {

    private NutritionDtos() {}

    public record GoalDto(double proteinG, double carbsG, double fatG, double waterMl) {
        public static GoalDto from(NutritionGoal g) {
            return new GoalDto(
                    g.getProteinGrams().doubleValue(),
                    g.getCarbsGrams().doubleValue(),
                    g.getFatGrams().doubleValue(),
                    g.getWaterMl().doubleValue()
            );
        }
    }

    /** One day's totals (grams and ml). All zeros when the day has no row. */
    public record DayTotalsDto(double proteinG, double carbsG, double fatG, double waterMl) {
        public static DayTotalsDto from(NutritionLog l) {
            return new DayTotalsDto(
                    l.getProteinGrams().doubleValue(),
                    l.getCarbsGrams().doubleValue(),
                    l.getFatGrams().doubleValue(),
                    l.getWaterMl().doubleValue()
            );
        }

        public static DayTotalsDto zero() {
            return new DayTotalsDto(0, 0, 0, 0);
        }
    }

    public record SummaryDto(GoalDto goal, DayTotalsDto intake, int burnedKcal) {}

    /** Macros to ADD to the day (the client sends the user's own calendar day). */
    public record FoodLogRequest(
            @NotNull LocalDate date,
            @NotNull @DecimalMin("0") @DecimalMax("5000") Double proteinG,
            @NotNull @DecimalMin("0") @DecimalMax("5000") Double carbsG,
            @NotNull @DecimalMin("0") @DecimalMax("5000") Double fatG
    ) {}

    public record WaterRequest(
            @NotNull LocalDate date,
            @NotNull @Min(1) @Max(10000) Integer amountMl
    ) {}

    /** POST /api/nutrition/estimate. */
    public record MealEstimateRequest(
            @jakarta.validation.constraints.NotBlank(message = "Describe the meal first.")
            @jakarta.validation.constraints.Size(max = 300, message = "Keep the description under 300 characters.")
            String description
    ) {}

    /** An estimate only: nothing is saved. confidence is LOW, MEDIUM or HIGH. */
    public record MealEstimateResponse(
            String name, double proteinG, double carbsG, double fatG, int kcal, String confidence, String note
    ) {}
}
