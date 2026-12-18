package com.ft.forma.dto;

import java.util.List;
import java.time.Instant;
import java.util.UUID;

/**
 * Provider-neutral structured answers. A null value means "unknown / not given": the server never
 * fills a missing number with a guess. Units are part of the field name or an explicit unit field.
 */
public final class StructuredDtos {

    private StructuredDtos() {}

    /** One ordered component in an AUTO coach response. MESSAGE carries text; plan blocks carry data. */
    public record ChatContentBlock(String type, String text, CoachData data) {}

    /** Persistable payload for an AUTO chat response containing one or more components. */
    public record AutoChatData(List<ChatContentBlock> blocks, WorkoutActionData action) implements CoachData {
        public AutoChatData(List<ChatContentBlock> blocks) { this(blocks, null); }
    }

    /** Server-created pending action. Never accepted from raw model output. */
    public record WorkoutActionData(
            UUID id,
            String type,
            String status,
            Instant createdAt,
            Instant expiresAt,
            WorkoutPlanData payload
    ) {}

    // ---------------------------------------------------------------- WORKOUT_PLAN

    public record WorkoutPlanData(
            String title,
            String goal,
            List<WorkoutDayData> days,
            List<String> notes
    ) implements CoachData {}

    /**
     * Explicit WORKOUT_PLAN response with server-created action metadata. The workout fields stay
     * at the root so existing Flutter plan parsing remains compatible; the action is optional and
     * is never accepted from raw model output.
     */
    public record ActionableWorkoutPlanData(
            String title,
            String goal,
            List<WorkoutDayData> days,
            List<String> notes,
            WorkoutActionData action
    ) implements CoachData {
        public ActionableWorkoutPlanData(WorkoutPlanData plan, WorkoutActionData action) {
            this(plan.title(), plan.goal(), plan.days(), plan.notes(), action);
        }

        public WorkoutPlanData planData() {
            return new WorkoutPlanData(title, goal, days, notes);
        }
    }

    /** One training day. name is free text such as "Day 1 - Push". */
    public record WorkoutDayData(
            String name,
            String focus,
            List<WorkoutExerciseData> exercises,
            Integer dayNumber
    ) {
        public WorkoutDayData(String name, String focus, List<WorkoutExerciseData> exercises) {
            this(name, focus, exercises, null);
        }
    }

    /** reps is text because it can be a range ("8-12"). restSeconds is in seconds. */
    public record WorkoutExerciseData(
            String name,
            Integer sets,
            String reps,
            Integer restSeconds,
            String notes,
            Integer targetReps
    ) {
        public WorkoutExerciseData(String name, Integer sets, String reps, Integer restSeconds, String notes) {
            this(name, sets, reps, restSeconds, notes, null);
        }
    }

    // ---------------------------------------------------------------- NUTRITION_PLAN

    /** caloriesKcal in kilocalories, the three macro targets in grams per day. */
    public record NutritionPlanData(
            String title,
            Integer caloriesKcal,
            Integer proteinGrams,
            Integer carbsGrams,
            Integer fatGrams,
            List<NutritionMealData> meals,
            List<String> notes
    ) implements CoachData {}

    public record NutritionMealData(
            String name,
            Integer caloriesKcal,
            List<FoodItemData> items,
            String notes
    ) {}

    /** quantity is always given with its unit ("g", "ml", "cup", "piece"...). */
    public record FoodItemData(
            String food,
            Double quantity,
            String unit,
            Integer caloriesKcal
    ) {}

    // ---------------------------------------------------------------- FOOD_ANALYSIS (Milestone 2B)

    /**
     * A photo-based ESTIMATE of one meal. Never a measurement: isEstimate is always true and the
     * assumptions / uncertainties say what the model could not see (oil, sauces, hidden
     * ingredients, real weight). null = unknown; the server never fills a number with a guess.
     * The user reviews and corrects it before anything is saved; nothing is stored automatically.
     * confidence (LOW|MEDIUM|HIGH) is the model's own rough self-rating, NOT a calibrated
     * probability; it is optional and only informative.
     */
    public record FoodAnalysisData(
            String summary,
            List<FoodAnalysisItemData> items,
            FoodTotalsData totals,
            List<String> assumptions,
            List<String> uncertainties,
            String confidence,
            boolean isEstimate
    ) implements CoachData {}

    /** One recognised food. portionAmount is always given with portionUnit ("g", "ml", "piece", "cup"...). */
    public record FoodAnalysisItemData(
            String name,
            String portionDescription,
            Double portionAmount,
            String portionUnit,
            Integer caloriesKcal,
            Double proteinG,
            Double carbsG,
            Double fatG
    ) {}

    /** Sum over the items that have a value (null when no item has one). Computed by the server. */
    public record FoodTotalsData(
            Integer caloriesKcal,
            Double proteinG,
            Double carbsG,
            Double fatG
    ) {}
}
