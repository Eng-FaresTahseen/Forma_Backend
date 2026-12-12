package com.ft.forma.service;

import com.ft.forma.dto.WorkoutDtos.PlanDayDto;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.entity.progress.WeightLog;
import com.ft.forma.entity.workout.WorkoutLog;
import com.ft.forma.logic.StatsCalculator;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;
import com.ft.forma.repository.nutrition.NutritionLogRepository;
import com.ft.forma.repository.progress.WeightLogRepository;
import com.ft.forma.repository.workout.WorkoutLogRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Builds the text the coach is told about the user. Runs in its own short read-only transaction
 * so the database connection is released before the (slow) AI call.
 *
 * What is included depends on what the question is about ({@link Topic}), so a nutrition question
 * does not ship the training history to the AI provider and vice versa:
 *  - PROFILE is always included;
 *  - no topic detected (empty set) = the original behaviour: targets, plan and recent workouts;
 *  - NUTRITION adds the last 7 days of nutrition logs;
 *  - PROGRESS adds the weight trend of the last 60 days.
 * Missing data is written as "unknown" / "none": nothing is guessed.
 */
@Component
public class CoachContextBuilder {

    /** What a question is about. */
    public enum Topic { WORKOUT, NUTRITION, PROGRESS }

    private static final String[] DAY_NAMES =
            {"Saturday", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday"};
    private static final int MAX_SESSIONS = 5;
    private static final int NUTRITION_LOG_DAYS = 7;
    private static final int WEIGHT_LOG_DAYS = 60;

    private static final String[] WORKOUT_WORDS = {
            "workout", "exercise", "train", "gym", "plan", "routine", "split", "squat", "bench", "deadlift",
            "muscle", "lift", "sets", "reps", "cardio", "stretch", "warm up", "warm-up",
            "تمرين", "تمارين", "جيم", "عضل", "رياضة"};
    private static final String[] NUTRITION_WORDS = {
            "eat", "meal", "food", "diet", "calorie", "protein", "carb", "macro", "nutrition", "breakfast",
            "lunch", "dinner", "snack", "water", "hungry", "recipe",
            "وجبة", "وجبات", "أكل", "اكل", "سعرات", "بروتين", "دايت", "غذاء", "نظام غذائي"};
    private static final String[] PROGRESS_WORDS = {
            "progress", "weight", "lose", "gain", "bulk", "cutting", "kg", "measure", "trend", "plateau",
            "وزن", "تخسيس", "تضخيم", "تقدم", "اخس", "أخس", "أزيد"};

    private final ProfileRepository profileRepository;
    private final NutritionGoalRepository goalRepository;
    private final WorkoutLogRepository logRepository;
    private final NutritionLogRepository nutritionLogRepository;
    private final WeightLogRepository weightLogRepository;
    private final WorkoutPlanService planService;

    public CoachContextBuilder(
            ProfileRepository profileRepository,
            NutritionGoalRepository goalRepository,
            WorkoutLogRepository logRepository,
            NutritionLogRepository nutritionLogRepository,
            WeightLogRepository weightLogRepository,
            WorkoutPlanService planService
    ) {
        this.profileRepository = profileRepository;
        this.goalRepository = goalRepository;
        this.logRepository = logRepository;
        this.nutritionLogRepository = nutritionLogRepository;
        this.weightLogRepository = weightLogRepository;
        this.planService = planService;
    }

    /** The topics a message is about (empty = no clear topic). Simple keyword match, English and Arabic. */
    public static Set<Topic> detectTopics(String message) {
        EnumSet<Topic> topics = EnumSet.noneOf(Topic.class);
        if (message == null || message.isBlank()) return topics;
        String m = message.toLowerCase(Locale.ROOT);
        if (containsAny(m, WORKOUT_WORDS)) topics.add(Topic.WORKOUT);
        if (containsAny(m, NUTRITION_WORDS)) topics.add(Topic.NUTRITION);
        if (containsAny(m, PROGRESS_WORDS)) topics.add(Topic.PROGRESS);
        return topics;
    }

    private static boolean containsAny(String text, String[] words) {
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }

    /** The original context (no topic information): profile, targets, plan and recent workouts. */
    public String build(UUID userId) {
        return build(userId, Set.of());
    }

    @Transactional(readOnly = true)
    public String build(UUID userId, Set<Topic> topics) {
        boolean broad = topics == null || topics.isEmpty();
        boolean workout = broad || topics.contains(Topic.WORKOUT);
        boolean targets = broad || topics.contains(Topic.NUTRITION);
        boolean nutritionLogs = !broad && topics.contains(Topic.NUTRITION);
        boolean progress = !broad && topics.contains(Topic.PROGRESS);

        StringBuilder sb = new StringBuilder();
        Optional<Profile> profile = profileRepository.findByUser_Id(userId);

        if (profile.isPresent()) {
            Profile p = profile.get();
            sb.append("PROFILE: goal ").append(orUnknown(p.getGoal()))
                    .append(", ").append(orUnknown(p.getGender()))
                    .append(", age ").append(ageOf(p))
                    .append(", ").append(Math.round(p.getWeight())).append(" kg, ")
                    .append(Math.round(p.getHeight())).append(" cm, trains ")
                    .append(p.getDaysPerWeek()).append(" days/week, ")
                    .append(orUnknown(p.getExperience())).append(", equipment ")
                    .append(orUnknown(p.getEquipment())).append(".\n");
            if (progress && p.getTargetWeightKg() != null) {
                sb.append("TARGET WEIGHT: ").append(trim(p.getTargetWeightKg())).append(" kg.\n");
            }
        } else {
            sb.append("PROFILE: unknown (the user has not filled in their profile).\n");
        }

        if (targets) {
            Optional<NutritionGoal> goal = goalRepository.findByUser_Id(userId);
            if (goal.isPresent()) {
                NutritionGoal g = goal.get();
                sb.append("DAILY TARGETS: protein ").append(grams(g.getProteinGrams()))
                        .append(" g, carbs ").append(grams(g.getCarbsGrams()))
                        .append(" g, fat ").append(grams(g.getFatGrams()))
                        .append(" g, water ").append(grams(g.getWaterMl())).append(" ml.\n");
            } else {
                sb.append("DAILY TARGETS: unknown (none set).\n");
            }
        }

        if (nutritionLogs) {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            List<NutritionLog> logs = new ArrayList<>(nutritionLogRepository.findAllByUser_IdAndLogDateBetween(
                    userId, today.minusDays(NUTRITION_LOG_DAYS - 1L), today));
            logs.sort(Comparator.comparing(NutritionLog::getLogDate));
            if (logs.isEmpty()) {
                sb.append("RECENT NUTRITION LOGS: none in the last ").append(NUTRITION_LOG_DAYS).append(" days.\n");
            } else {
                sb.append("RECENT NUTRITION LOGS (oldest first):\n");
                for (NutritionLog l : logs) {
                    sb.append("- ").append(l.getLogDate())
                            .append(": protein ").append(grams(l.getProteinGrams()))
                            .append(" g, carbs ").append(grams(l.getCarbsGrams()))
                            .append(" g, fat ").append(grams(l.getFatGrams()))
                            .append(" g, water ").append(grams(l.getWaterMl())).append(" ml\n");
                }
            }
        }

        if (progress) {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            List<WeightLog> weights = weightLogRepository
                    .findAllByUser_IdAndLogDateGreaterThanEqualOrderByLogDateAsc(
                            userId, today.minusDays(WEIGHT_LOG_DAYS));
            if (weights.isEmpty()) {
                sb.append("WEIGHT LOGS: none in the last ").append(WEIGHT_LOG_DAYS).append(" days.\n");
            } else {
                WeightLog first = weights.get(0);
                WeightLog last = weights.get(weights.size() - 1);
                double change = last.getWeightKg().doubleValue() - first.getWeightKg().doubleValue();
                sb.append("WEIGHT TREND (last ").append(WEIGHT_LOG_DAYS).append(" days): ")
                        .append(weights.size()).append(" entries, from ")
                        .append(trim(first.getWeightKg().doubleValue())).append(" kg on ").append(first.getLogDate())
                        .append(" to ").append(trim(last.getWeightKg().doubleValue())).append(" kg on ")
                        .append(last.getLogDate()).append(" (change ")
                        .append(change >= 0 ? "+" : "").append(trim(Math.round(change * 10) / 10.0)).append(" kg).\n");
            }
        }

        if (workout) {
            appendWorkoutSections(sb, userId);
        }
        return sb.toString();
    }

    private void appendWorkoutSections(StringBuilder sb, UUID userId) {
        Optional<com.ft.forma.dto.WorkoutDtos.PlanDto> saved = planService.findPlan(userId);
        if (saved.isPresent()) {
            var plan = saved.get();
            sb.append("PLAN \"").append(plan.name()).append("\":\n");
            for (PlanDayDto d : plan.days()) {
                sb.append("- ").append(DAY_NAMES[d.dayNumber()]).append(" (").append(d.name()).append("): ");
                StringJoiner j = new StringJoiner(", ");
                d.exercises().forEach(e -> j.add(e.exerciseName() + " x" + e.sets().size()));
                sb.append(j).append('\n');
            }
        } else {
            sb.append("PLAN: none saved yet.\n");
        }

        Instant since = Instant.now().minus(Duration.ofDays(30));
        List<WorkoutLog> rows = logRepository
                .findAllByUser_IdAndPerformedAtGreaterThanEqualOrderByPerformedAtAsc(userId, since);

        Map<String, List<WorkoutLog>> sessions = new LinkedHashMap<>();
        for (WorkoutLog r : rows) {
            String key = r.getSessionId() != null
                    ? r.getSessionId().toString()
                    : r.getPerformedAt() + "|" + r.getWorkoutDayName();
            sessions.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        List<List<WorkoutLog>> recent = new ArrayList<>(sessions.values());
        if (recent.size() > MAX_SESSIONS) {
            recent = recent.subList(recent.size() - MAX_SESSIONS, recent.size());
        }
        if (recent.isEmpty()) {
            sb.append("RECENT WORKOUTS: none logged in the last 30 days.\n");
        } else {
            sb.append("RECENT WORKOUTS (oldest first):\n");
            for (List<WorkoutLog> s : recent) {
                WorkoutLog first = s.get(0);
                LocalDate d = StatsCalculator.localDate(first.getLogDate(), first.getPerformedAt(), 0);
                Map<String, double[]> top = new LinkedHashMap<>(); // name -> {kg, reps}
                for (WorkoutLog r : s) {
                    double[] best = top.computeIfAbsent(r.getExerciseName(), k -> new double[]{-1, 0});
                    double kg = r.getWeightKg().doubleValue();
                    if (kg > best[0]) {
                        best[0] = kg;
                        best[1] = r.getReps();
                    }
                }
                StringJoiner j = new StringJoiner("; ");
                top.forEach((name, b) -> j.add(name + " " + Math.round(b[1]) + " x " + trim(b[0]) + " kg"));
                sb.append("- ").append(d).append(" ").append(first.getWorkoutDayName())
                        .append(": ").append(j).append('\n');
            }
        }
    }

    private static String ageOf(Profile p) {
        if (p.getBirthDate() == null) return "unknown";
        return String.valueOf(Period.between(p.getBirthDate(), LocalDate.now(ZoneOffset.UTC)).getYears());
    }

    private static String orUnknown(Object o) {
        return o == null ? "unknown" : String.valueOf(o);
    }

    private static String grams(java.math.BigDecimal v) {
        return v == null ? "unknown" : String.valueOf(v.intValue());
    }

    private static String trim(double kg) {
        return kg == Math.floor(kg) ? String.valueOf((long) kg) : String.valueOf(kg);
    }
}
