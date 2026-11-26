package com.ft.forma.logic;

import com.ft.forma.entity.identity.enums.GenderEnum;
import com.ft.forma.entity.identity.enums.GoalEnum;

import java.time.LocalDate;
import java.time.Period;

/** Daily macro and water targets generated at onboarding. */
public final class NutritionCalculator {

    private NutritionCalculator() {}

    public record Targets(double proteinG, double carbsG, double fatG, double waterMl) {}

    public static Targets compute(
            GoalEnum goal,
            GenderEnum gender,
            LocalDate birthDate,
            double weightKg,
            double heightCm,
            int daysPerWeek,
            LocalDate today
    ) {
        int age = Math.max(14, Period.between(birthDate, today).getYears());

        // Mifflin-St Jeor
        double bmr = 10 * weightKg + 6.25 * heightCm - 5 * age
                + (gender == GenderEnum.MALE ? 5 : -161);

        double activity = daysPerWeek <= 2 ? 1.375 : (daysPerWeek <= 4 ? 1.45 : 1.55);
        double tdee = bmr * activity;

        double kcal = switch (goal) {
            case BUILD_MUSCLE -> tdee * 1.10;
            case LOSE_FAT -> tdee * 0.80;
            case GET_STRONGER -> tdee * 1.05;
            case STAY_ACTIVE -> tdee;
        };
        double floor = gender == GenderEnum.MALE ? 1500 : 1200;
        kcal = Math.max(kcal, floor);

        double proteinPerKg = switch (goal) {
            case BUILD_MUSCLE -> 2.0;
            case LOSE_FAT -> 2.2;
            case GET_STRONGER -> 1.8;
            case STAY_ACTIVE -> 1.6;
        };
        double protein = Math.round(weightKg * proteinPerKg);
        double fat = Math.round(Math.max(weightKg * 0.6, kcal * 0.25 / 9));
        double carbs = Math.round(Math.max(50, (kcal - protein * 4 - fat * 9) / 4));

        double water = Math.round(weightKg * 35 / 100.0) * 100;
        water = Math.min(5000, Math.max(1500, water));

        return new Targets(protein, carbs, fat, water);
    }
}
