package com.ft.forma.dto;

import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.enums.EquipmentEnum;
import com.ft.forma.entity.identity.enums.ExperienceEnum;
import com.ft.forma.entity.identity.enums.GenderEnum;
import com.ft.forma.entity.identity.enums.GoalEnum;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;

import java.time.LocalDate;

public final class ProfileDtos {

    private ProfileDtos() {}

    /** Body of POST /api/profile/onboarding. */
    public record OnboardingRequest(
            @NotNull GoalEnum goal,
            @NotNull GenderEnum gender,
            @NotNull @Past LocalDate birthDate,
            @NotNull @DecimalMin("20") @DecimalMax("500") Double weightKg,
            @NotNull @DecimalMin("50") @DecimalMax("260") Double heightCm,
            @NotNull @Min(1) @Max(7) Integer daysPerWeek,
            @NotNull ExperienceEnum experience,
            @NotNull EquipmentEnum equipment
    ) {}

    /** PUT /api/profile/target-weight. Null clears the optional target. */
    public record TargetWeightRequest(
            @jakarta.validation.constraints.DecimalMin("20")
            @jakarta.validation.constraints.DecimalMax("500")
            Double targetWeightKg
    ) {}

    /** GET /api/profile/me and the "profile" of the onboarding answer. */
    public record ProfileDto(
            GoalEnum goal,
            GenderEnum gender,
            LocalDate birthDate,
            double weightKg,
            double heightCm,
            int daysPerWeek,
            ExperienceEnum experience,
            EquipmentEnum equipment,
            Double targetWeightKg
    ) {
        public static ProfileDto from(Profile p) {
            return new ProfileDto(
                    p.getGoal(), p.getGender(), p.getBirthDate(),
                    p.getWeight(), p.getHeight(), p.getDaysPerWeek(),
                    p.getExperience(), p.getEquipment(), p.getTargetWeightKg()
            );
        }
    }

    public record OnboardingResponse(
            ProfileDto profile,
            NutritionDtos.GoalDto nutritionGoal,
            WorkoutDtos.PlanDto workoutPlan
    ) {}
}
