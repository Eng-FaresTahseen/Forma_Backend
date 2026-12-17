package com.ft.forma.service;

import com.ft.forma.dto.WorkoutDtos.PlanDayDto;
import com.ft.forma.dto.WorkoutDtos.PlanDto;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Consumer;

/**
 * Builds the text the coach is told about the user (Milestone 3A).
 *
 * Every database read uses the user id passed in by the caller (always the authenticated user) and is
 * bounded. Each section runs in its own short read-only transaction, so no connection is held while the
 * (slow) AI call runs, and one failing section cannot poison the others: it is replaced by an
 * "unavailable" line and the rest of the context is still sent. Nothing is cached; every call reads the
 * current rows, so edits to profile, plans and logs show up in the very next request.
 *
 * What is included depends on what the question is about ({@link Topic}):
 *  - TODAY and PROFILE (first name, age, latest weight, height, goal, training setup) are always included;
 *  - no topic detected (empty set) = broad: daily targets, workout plan, today's schedule, adherence and
 *    the last 7 days of sessions;
 *  - NUTRITION adds targets, today's progress and the last 7 days of nutrition totals;
 *  - PROGRESS adds the target weight and the weight trend of the last 60 days.
 * Missing data is written as "unknown" / "not recorded": nothing is guessed and nothing is shown as zero.
 * Never included: email, password hash, tokens, subscription or payment data, support tickets.
 */
@Component
public class CoachContextBuilder {

    private static final Logger log = LoggerFactory.getLogger(CoachContextBuilder.class);

    /** What a question is about. */
    public enum Topic { WORKOUT, NUTRITION, PROGRESS }

    /** Index = PlanDayDto.dayNumber (0 = Saturday). */
    private static final String[] DAY_NAMES =
            {"Saturday", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday"};
    static final int MAX_SESSIONS = 7;
    static final int RECENT_DAYS = 7;
    static final int NUTRITION_LOG_DAYS = 7;
    static final int WEIGHT_LOG_DAYS = 60;
    static final int WORKOUT_HISTORY_DAYS = 30;

    private static final String[] WORKOUT_WORDS = {
            "workout", "exercise", "train", "gym", "plan", "routine", "split", "squat", "bench", "deadlift",
            "muscle", "lift", "sets", "reps", "cardio", "stretch", "warm up", "warm-up",
            "session", "streak", "consisten", "adheren",
            "تمرين", "تمارين", "جيم", "عضل", "رياضة", "خطة", "جدول", "برنامج", "بلان", "تدريب"};
    private static final String[] NUTRITION_WORDS = {
            "eat", "meal", "food", "diet", "calorie", "protein", "carb", "macro", "nutrition", "breakfast",
            "lunch", "dinner", "snack", "water", "hungry", "recipe", "kcal",
            "وجبة", "وجبات", "أكل", "اكل", "سعرات", "بروتين", "دايت", "غذاء", "غذائ", "تغذية", "نظام غذائي", "أكل صحي"};
    private static final String[] PROGRESS_WORDS = {
            "progress", "weight", "lose", "gain", "bulk", "cutting", "kg", "measure", "trend", "plateau",
            "وزن", "تخسيس", "تضخيم", "تقدم", "اخس", "أخس", "أزيد"};

    private final ProfileRepository profileRepository;
    private final NutritionGoalRepository goalRepository;
    private final WorkoutLogRepository logRepository;
    private final NutritionLogRepository nutritionLogRepository;
    private final WeightLogRepository weightLogRepository;
    private final WorkoutPlanService planService;
    private final TransactionTemplate tx;

    public CoachContextBuilder(
            ProfileRepository profileRepository,
            NutritionGoalRepository goalRepository,
            WorkoutLogRepository logRepository,
            NutritionLogRepository nutritionLogRepository,
            WeightLogRepository weightLogRepository,
            WorkoutPlanService planService,
            PlatformTransactionManager transactionManager
    ) {
        this.profileRepository = profileRepository;
        this.goalRepository = goalRepository;
        this.logRepository = logRepository;
        this.nutritionLogRepository = nutritionLogRepository;
        this.weightLogRepository = weightLogRepository;
        this.planService = planService;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setReadOnly(true);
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

    /** The broad context (no topic information). */
    public String build(UUID userId) {
        return build(userId, Set.of());
    }

    /**
     * Not transactional itself: each section opens its own short read-only transaction (see class doc).
     * {@code userId} must come from the authenticated principal; there is no other way to reach user data here.
     */
    public String build(UUID userId, Set<Topic> topics) {
        boolean broad = topics == null || topics.isEmpty();
        boolean workout = broad || topics.contains(Topic.WORKOUT);
        boolean targets = broad || topics.contains(Topic.NUTRITION);
        boolean nutritionLogs = !broad && topics.contains(Topic.NUTRITION);
        boolean progress = !broad && topics.contains(Topic.PROGRESS);

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Integer[] daysPerWeek = new Integer[1]; // filled by the profile section, read by the workout section

        StringBuilder sb = new StringBuilder();
        sb.append("TODAY: ").append(dayName(dayIndex(today))).append(' ').append(today)
                .append(" (all dates are UTC days; yesterday = ").append(today.minusDays(1)).append(").\n");

        section(sb, "PROFILE", p -> appendProfile(p, userId, progress, daysPerWeek));
        if (targets) section(sb, "NUTRITION", p -> appendNutrition(p, userId, today, nutritionLogs));
        if (progress) section(sb, "WEIGHT TREND", p -> appendWeightTrend(p, userId, today));
        if (workout) section(sb, "WORKOUT", p -> appendWorkout(p, userId, today, daysPerWeek[0]));
        return sb.toString();
    }

    /** Runs one section in its own read-only transaction; on failure logs the exception type only (no data). */
    private void section(StringBuilder sb, String label, Consumer<StringBuilder> body) {
        StringBuilder part = new StringBuilder();
        try {
            tx.executeWithoutResult(status -> body.accept(part));
            sb.append(part);
        } catch (RuntimeException e) {
            log.warn("Coach context section {} unavailable: {}", label, e.getClass().getSimpleName());
            sb.append(label).append(": unavailable right now (do not guess it; say so if asked).\n");
        }
    }

    // ------------------------------------------------------------------ profile

    private void appendProfile(StringBuilder sb, UUID userId, boolean progress, Integer[] daysPerWeek) {
        Optional<Profile> profile = profileRepository.findByUser_Id(userId);
        if (profile.isEmpty()) {
            sb.append("PROFILE: unknown (the user has not filled in their profile).\n");
            return;
        }
        Profile p = profile.get();
        daysPerWeek[0] = p.getDaysPerWeek() > 0 ? p.getDaysPerWeek() : null;

        String weight;
        Optional<WeightLog> latest = weightLogRepository.findFirstByUser_IdOrderByLogDateDesc(userId);
        if (latest.isPresent() && latest.get().getWeightKg() != null && latest.get().getWeightKg().signum() > 0) {
            weight = trim(latest.get().getWeightKg().doubleValue()) + " kg (logged " + latest.get().getLogDate() + ")";
        } else if (p.getWeight() > 0) {
            weight = trim(p.getWeight()) + " kg (from profile)";
        } else {
            weight = "unknown";
        }
        String height = p.getHeight() > 0 ? Math.round(p.getHeight()) + " cm" : "unknown";
        String days = p.getDaysPerWeek() > 0 ? p.getDaysPerWeek() + " days/week" : "unknown";
        String first = firstName(p);

        sb.append("PROFILE: ");
        if (first != null) sb.append("name ").append(first).append(", ");
        sb.append("goal ").append(orUnknown(p.getGoal()))
                .append(", ").append(orUnknown(p.getGender()))
                .append(", age ").append(ageOf(p))
                .append(", weight ").append(weight)
                .append(", height ").append(height)
                .append(", trains ").append(days)
                .append(", ").append(orUnknown(p.getExperience()))
                .append(", equipment ").append(orUnknown(p.getEquipment())).append(".\n");
        sb.append("NOT RECORDED BY THE APP: activity level, dietary preferences or restrictions, body measurements.\n");
        if (progress && p.getTargetWeightKg() != null) {
            sb.append("TARGET WEIGHT: ").append(trim(p.getTargetWeightKg())).append(" kg.\n");
        }
    }

    private static String firstName(Profile p) {
        User u = p.getUser();
        String n = u == null ? null : u.getName();
        if (n == null || n.isBlank()) return null;
        String first = n.trim().split("\\s+")[0];
        return first.length() > 40 ? first.substring(0, 40) : first;
    }

    // ---------------------------------------------------------------- nutrition

    private void appendNutrition(StringBuilder sb, UUID userId, LocalDate today, boolean withLogs) {
        NutritionGoal goal = goalRepository.findByUser_Id(userId).orElse(null);
        Double targetKcal = null;
        if (goal != null) {
            sb.append("DAILY TARGETS: protein ").append(grams(goal.getProteinGrams()))
                    .append(" g, carbs ").append(grams(goal.getCarbsGrams()))
                    .append(" g, fat ").append(grams(goal.getFatGrams()))
                    .append(" g, water ").append(grams(goal.getWaterMl())).append(" ml");
            targetKcal = kcal(goal.getProteinGrams(), goal.getCarbsGrams(), goal.getFatGrams());
            if (targetKcal != null) {
                sb.append(" (about ").append(Math.round(targetKcal))
                        .append(" kcal, derived from the macros at 4/4/9 kcal per g; the app stores no separate calorie target)");
            }
            sb.append(".\n");
        } else {
            sb.append("DAILY TARGETS: unknown (none set).\n");
        }
        if (!withLogs) return;

        sb.append("NUTRITION LOG NOTE: the app stores only daily totals (protein, carbs, fat, water); "
                + "individual meals or foods are not available.\n");
        LocalDate from = today.minusDays(NUTRITION_LOG_DAYS - 1L);
        List<NutritionLog> logs = new ArrayList<>(
                nutritionLogRepository.findAllByUser_IdAndLogDateBetween(userId, from, today));
        logs.sort(Comparator.comparing(NutritionLog::getLogDate));

        Map<LocalDate, NutritionLog> byDate = new HashMap<>();
        for (NutritionLog l : logs) byDate.put(l.getLogDate(), l);

        NutritionLog todayLog = byDate.get(today);
        if (todayLog == null) {
            sb.append("TODAY SO FAR: no entry logged yet today (unknown, not zero).\n");
        } else {
            sb.append("TODAY SO FAR: ").append(progressLine(todayLog, goal, targetKcal)).append('\n');
        }

        if (logs.isEmpty()) {
            sb.append("RECENT NUTRITION LOGS: no entries in the last ").append(NUTRITION_LOG_DAYS)
                    .append(" days (not recorded; this does not mean the user ate nothing).\n");
            return;
        }
        sb.append("RECENT NUTRITION LOGS (oldest first, calories derived from macros):\n");
        for (NutritionLog l : logs) {
            Double k = kcal(l.getProteinGrams(), l.getCarbsGrams(), l.getFatGrams());
            sb.append("- ").append(l.getLogDate())
                    .append(": protein ").append(grams(l.getProteinGrams()))
                    .append(" g, carbs ").append(grams(l.getCarbsGrams()))
                    .append(" g, fat ").append(grams(l.getFatGrams())).append(" g");
            if (k != null) sb.append(" (~").append(Math.round(k)).append(" kcal)");
            sb.append(", water ").append(grams(l.getWaterMl())).append(" ml\n");
        }
        StringJoiner missing = new StringJoiner(", ");
        for (int i = NUTRITION_LOG_DAYS - 1; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            if (!d.equals(today) && !byDate.containsKey(d)) missing.add(d.toString());
        }
        if (missing.length() > 0) {
            sb.append("NO ENTRY ON: ").append(missing)
                    .append(" (not recorded; not necessarily nothing eaten).\n");
        }
    }

    private static String progressLine(NutritionLog l, NutritionGoal g, Double targetKcal) {
        StringBuilder s = new StringBuilder();
        s.append("protein ").append(ofTarget(l.getProteinGrams(), g == null ? null : g.getProteinGrams()))
                .append(" g, carbs ").append(ofTarget(l.getCarbsGrams(), g == null ? null : g.getCarbsGrams()))
                .append(" g, fat ").append(ofTarget(l.getFatGrams(), g == null ? null : g.getFatGrams()))
                .append(" g");
        Double eaten = kcal(l.getProteinGrams(), l.getCarbsGrams(), l.getFatGrams());
        if (eaten != null) {
            s.append(", ~").append(Math.round(eaten)).append(" kcal");
            if (targetKcal != null) {
                long left = Math.round(targetKcal) - Math.round(eaten);
                s.append(" of ~").append(Math.round(targetKcal)).append(" target (")
                        .append(left >= 0 ? "~" + left + " kcal left" : "~" + (-left) + " kcal over").append(')');
            }
        }
        s.append(", water ").append(ofTarget(l.getWaterMl(), g == null ? null : g.getWaterMl())).append(" ml");
        return s.toString();
    }

    // ----------------------------------------------------------------- progress

    private void appendWeightTrend(StringBuilder sb, UUID userId, LocalDate today) {
        List<WeightLog> weights = weightLogRepository
                .findAllByUser_IdAndLogDateGreaterThanEqualOrderByLogDateAsc(userId, today.minusDays(WEIGHT_LOG_DAYS));
        if (weights.isEmpty()) {
            sb.append("WEIGHT LOGS: none in the last ").append(WEIGHT_LOG_DAYS).append(" days.\n");
            return;
        }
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

    // ------------------------------------------------------------------ workout

    private void appendWorkout(StringBuilder sb, UUID userId, LocalDate today, Integer daysPerWeek) {
        int todayIdx = dayIndex(today);
        Optional<PlanDto> saved = planService.findPlan(userId);
        if (saved.isPresent()) {
            PlanDto plan = saved.get();
            PlanDayDto scheduledToday = null;
            sb.append("PLAN \"").append(plan.name()).append("\":\n");
            for (PlanDayDto d : plan.days()) {
                sb.append("- ").append(dayName(d.dayNumber())).append(" (").append(d.name()).append("): ")
                        .append(exerciseList(d)).append('\n');
                if (d.dayNumber() == todayIdx) scheduledToday = d;
            }
            if (scheduledToday != null) {
                sb.append("SCHEDULED TODAY (").append(dayName(todayIdx)).append("): ")
                        .append(scheduledToday.name()).append(" - ").append(exerciseList(scheduledToday)).append('\n');
            } else {
                sb.append("SCHEDULED TODAY (").append(dayName(todayIdx)).append("): no plan day (rest day).\n");
            }
        } else {
            sb.append("PLAN: none saved yet.\n");
        }

        Instant since = Instant.now().minus(Duration.ofDays(WORKOUT_HISTORY_DAYS));
        List<WorkoutLog> rows = logRepository
                .findAllByUser_IdAndPerformedAtGreaterThanEqualOrderByPerformedAtAsc(userId, since);

        Map<String, List<WorkoutLog>> grouped = new LinkedHashMap<>();
        for (WorkoutLog r : rows) {
            String key = r.getSessionId() != null
                    ? r.getSessionId().toString()
                    : r.getPerformedAt() + "|" + r.getWorkoutDayName();
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        List<List<WorkoutLog>> sessions = new ArrayList<>(grouped.values());
        if (sessions.isEmpty()) {
            sb.append("WORKOUT ADHERENCE: no sessions recorded in the last ").append(WORKOUT_HISTORY_DAYS)
                    .append(" days (not recorded; this does not prove the user did not exercise).\n");
            return;
        }

        LocalDate recentFrom = today.minusDays(RECENT_DAYS - 1L);
        List<List<WorkoutLog>> recent = new ArrayList<>();
        boolean doneToday = false;
        for (List<WorkoutLog> s : sessions) {
            LocalDate d = sessionDate(s);
            if (!d.isBefore(recentFrom)) recent.add(s);
            if (d.equals(today)) doneToday = true;
        }
        int last7 = recent.size();
        if (recent.size() > MAX_SESSIONS) recent = recent.subList(recent.size() - MAX_SESSIONS, recent.size());

        List<WorkoutLog> lastSession = sessions.get(sessions.size() - 1);
        sb.append("WORKOUT ADHERENCE: ").append(last7).append(" session(s) in the last ").append(RECENT_DAYS)
                .append(" days (plan target: ").append(daysPerWeek == null ? "unknown" : daysPerWeek + "/week")
                .append("), ").append(sessions.size()).append(" in the last ").append(WORKOUT_HISTORY_DAYS)
                .append(" days; today's session ").append(doneToday ? "logged" : "not logged yet")
                .append(". Last session: ").append(sessionDate(lastSession)).append(' ')
                .append(lastSession.get(0).getWorkoutDayName()).append(".\n");

        if (recent.isEmpty()) {
            sb.append("RECENT WORKOUTS: none in the last ").append(RECENT_DAYS).append(" days.\n");
            return;
        }
        sb.append("RECENT WORKOUTS (last ").append(RECENT_DAYS).append(" days, oldest first):\n");
        for (List<WorkoutLog> s : recent) {
            WorkoutLog first = s.get(0);
            Map<String, double[]> top = new LinkedHashMap<>(); // name -> {best kg, reps at best, set count}
            int seconds = 0;
            for (WorkoutLog r : s) {
                double[] best = top.computeIfAbsent(r.getExerciseName(), k -> new double[]{-1, 0, 0});
                double kg = r.getWeightKg() == null ? 0 : r.getWeightKg().doubleValue();
                best[2]++;
                if (kg > best[0]) {
                    best[0] = kg;
                    best[1] = r.getReps();
                }
                if (r.getSessionDurationSeconds() != null) seconds = Math.max(seconds, r.getSessionDurationSeconds());
            }
            StringJoiner j = new StringJoiner("; ");
            top.forEach((name, b) -> j.add(name + " " + Math.round(b[2]) + " sets, best "
                    + (b[0] > 0 ? Math.round(b[1]) + " x " + trim(b[0]) + " kg" : Math.round(b[1]) + " reps")));
            sb.append("- ").append(sessionDate(s)).append(' ').append(first.getWorkoutDayName());
            if (seconds > 0) sb.append(" (").append(Math.max(1, Math.round(seconds / 60.0))).append(" min)");
            sb.append(": ").append(j).append('\n');
        }
    }

    private static String exerciseList(PlanDayDto d) {
        StringJoiner j = new StringJoiner(", ");
        d.exercises().forEach(e -> j.add(e.exerciseName() + " x" + e.sets().size()));
        return j.toString();
    }

    private static LocalDate sessionDate(List<WorkoutLog> session) {
        WorkoutLog first = session.get(0);
        return StatsCalculator.localDate(first.getLogDate(), first.getPerformedAt(), 0);
    }

    // ------------------------------------------------------------------ helpers

    /** Plan day numbers count from Saturday = 0 (same convention as the stored plan). */
    private static int dayIndex(LocalDate date) {
        return (date.getDayOfWeek().getValue() + 1) % 7;
    }

    private static String dayName(int dayNumber) {
        return dayNumber >= 0 && dayNumber < DAY_NAMES.length ? DAY_NAMES[dayNumber] : "day " + dayNumber;
    }

    private static String ageOf(Profile p) {
        if (p.getBirthDate() == null) return "unknown";
        return String.valueOf(Period.between(p.getBirthDate(), LocalDate.now(ZoneOffset.UTC)).getYears());
    }

    private static String orUnknown(Object o) {
        return o == null ? "unknown" : String.valueOf(o);
    }

    private static String grams(BigDecimal v) {
        return v == null ? "unknown" : String.valueOf(v.intValue());
    }

    private static String ofTarget(BigDecimal done, BigDecimal target) {
        return grams(done) + "/" + (target == null ? "?" : String.valueOf(target.intValue()));
    }

    /** 4/4/9 kcal per gram, or null if any macro is missing. */
    private static Double kcal(BigDecimal protein, BigDecimal carbs, BigDecimal fat) {
        if (protein == null || carbs == null || fat == null) return null;
        return protein.doubleValue() * 4 + carbs.doubleValue() * 4 + fat.doubleValue() * 9;
    }

    private static String trim(double kg) {
        return kg == Math.floor(kg) ? String.valueOf((long) kg) : String.valueOf(kg);
    }
}
