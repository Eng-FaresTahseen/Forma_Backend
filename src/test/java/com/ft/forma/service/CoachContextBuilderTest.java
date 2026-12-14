package com.ft.forma.service;

import com.ft.forma.dto.WorkoutDtos.PlanDayDto;
import com.ft.forma.dto.WorkoutDtos.PlanDto;
import com.ft.forma.dto.WorkoutDtos.PlanExerciseDto;
import com.ft.forma.dto.WorkoutDtos.PlanSetDto;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.enums.GoalEnum;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.entity.progress.WeightLog;
import com.ft.forma.entity.workout.WorkoutLog;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;
import com.ft.forma.repository.nutrition.NutritionLogRepository;
import com.ft.forma.repository.progress.WeightLogRepository;
import com.ft.forma.repository.workout.WorkoutLogRepository;
import com.ft.forma.service.CoachContextBuilder.Topic;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * CoachContextBuilder with every repository mocked (no database, no AI provider, no Spring context):
 * user scoping, missing data, bounded windows, freshness and per-section failure handling.
 */
class CoachContextBuilderTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID otherId = UUID.randomUUID();
    private final LocalDate today = LocalDate.now(ZoneOffset.UTC);

    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final NutritionGoalRepository goals = mock(NutritionGoalRepository.class);
    private final WorkoutLogRepository workoutLogs = mock(WorkoutLogRepository.class);
    private final NutritionLogRepository nutritionLogs = mock(NutritionLogRepository.class);
    private final WeightLogRepository weightLogs = mock(WeightLogRepository.class);
    private final WorkoutPlanService plans = mock(WorkoutPlanService.class);
    private final CoachContextBuilder builder = new CoachContextBuilder(
            profiles, goals, workoutLogs, nutritionLogs, weightLogs, plans, mock(PlatformTransactionManager.class));

    // ------------------------------------------------------------ fixtures

    /** Built WITHOUT any {@code when(...)}: it is called inside {@code when(profiles...).thenReturn(...)} (nested stubbing is illegal). */
    private Profile profile(String name, double weight, double height, LocalDate birth) {
        User u = mock(User.class, inv -> "getName".equals(inv.getMethod().getName()) ? name : RETURNS_DEFAULTS.answer(inv));
        java.util.Map<String, Object> v = new java.util.HashMap<>();
        v.put("getUser", u);
        v.put("getGoal", GoalEnum.LOSE_FAT);
        v.put("getWeight", weight);
        v.put("getHeight", height);
        v.put("getBirthDate", birth);
        v.put("getDaysPerWeek", 4);
        v.put("getTargetWeightKg", null);
        return mock(Profile.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    private NutritionGoal goal(int protein, int carbs, int fat, int water) {
        // No when(...) here: this helper is called inside other stubbing (nested stubbing is illegal in Mockito).
        java.util.Map<String, Object> v = new java.util.HashMap<>();
        v.put("getProteinGrams", BigDecimal.valueOf(protein));
        v.put("getCarbsGrams", BigDecimal.valueOf(carbs));
        v.put("getFatGrams", BigDecimal.valueOf(fat));
        v.put("getWaterMl", BigDecimal.valueOf(water));
        return mock(NutritionGoal.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    private NutritionLog nutritionLog(LocalDate d, int protein, int carbs, int fat, int water) {
        // No when(...) here: this helper is called inside other stubbing (nested stubbing is illegal in Mockito).
        java.util.Map<String, Object> v = new java.util.HashMap<>();
        v.put("getLogDate", d);
        v.put("getProteinGrams", BigDecimal.valueOf(protein));
        v.put("getCarbsGrams", BigDecimal.valueOf(carbs));
        v.put("getFatGrams", BigDecimal.valueOf(fat));
        v.put("getWaterMl", BigDecimal.valueOf(water));
        return mock(NutritionLog.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    private WeightLog weight(LocalDate d, double kg) {
        // No when(...) here: this helper is called inside other stubbing (nested stubbing is illegal in Mockito).
        java.util.Map<String, Object> v = new java.util.HashMap<>();
        v.put("getLogDate", d);
        v.put("getWeightKg", BigDecimal.valueOf(kg));
        return mock(WeightLog.class, inv -> v.containsKey(inv.getMethod().getName())
                ? v.get(inv.getMethod().getName()) : RETURNS_DEFAULTS.answer(inv));
    }

    private WorkoutLog set(UUID session, Instant at, String day, String exercise, int reps, double kg, Integer secs) {
        WorkoutLog w = mock(WorkoutLog.class);
        when(w.getSessionId()).thenReturn(session);
        when(w.getPerformedAt()).thenReturn(at);
        when(w.getWorkoutDayName()).thenReturn(day);
        when(w.getExerciseName()).thenReturn(exercise);
        when(w.getReps()).thenReturn(reps);
        when(w.getWeightKg()).thenReturn(BigDecimal.valueOf(kg));
        when(w.getSessionDurationSeconds()).thenReturn(secs);
        return w;
    }

    private void stubWorkoutRows(List<WorkoutLog> rows) {
        when(workoutLogs.findAllByUser_IdAndPerformedAtGreaterThanEqualOrderByPerformedAtAsc(eq(userId), any()))
                .thenReturn(rows);
    }

    // --------------------------------------------------------------- tests

    @Test
    void usesOnlyTheGivenUserAndNeverReturnsAnotherUsersData() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara Ali", 70, 170, today.minusYears(30).minusDays(1))));
        when(profiles.findByUser_Id(otherId)).thenReturn(Optional.of(profile("Mallory Intruder", 99, 199, today.minusYears(50))));

        String ctx = builder.build(userId, Set.of(Topic.WORKOUT, Topic.NUTRITION, Topic.PROGRESS));

        assertTrue(ctx.contains("name Sara"), ctx);
        assertTrue(ctx.contains("age 30"), ctx);
        assertFalse(ctx.contains("Mallory"), ctx);
        verify(profiles).findByUser_Id(userId);
        verify(profiles, never()).findByUser_Id(otherId);
        verify(goals, never()).findByUser_Id(otherId);
        verify(plans, never()).findPlan(otherId);
        verify(weightLogs, never()).findFirstByUser_IdOrderByLogDateDesc(otherId);
        // only the first name is sent; nothing else from the user row
        assertFalse(ctx.contains("Ali"), ctx);
        assertFalse(ctx.toLowerCase().contains("email"), ctx);
        assertFalse(ctx.toLowerCase().contains("password"), ctx);
    }

    @Test
    void missingProfileFieldsAreUnknownNeverZero() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("  ", 0, 0, null)));

        String ctx = builder.build(userId, Set.of(Topic.PROGRESS));

        assertTrue(ctx.contains("weight unknown"), ctx);
        assertTrue(ctx.contains("height unknown"), ctx);
        assertTrue(ctx.contains("age unknown"), ctx);
        assertFalse(ctx.contains("name "), ctx);
        assertFalse(ctx.contains(" 0 kg"), ctx);
        assertFalse(ctx.contains(" 0 cm"), ctx);
    }

    @Test
    void missingProfileRowIsReportedAsUnknown() {
        String ctx = builder.build(userId);
        assertTrue(ctx.contains("PROFILE: unknown"), ctx);
    }

    @Test
    void latestLoggedWeightWinsOverProfileWeight() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 80, 170, null)));
        when(weightLogs.findFirstByUser_IdOrderByLogDateDesc(userId)).thenReturn(Optional.of(weight(today.minusDays(2), 74.5)));

        String ctx = builder.build(userId);

        assertTrue(ctx.contains("weight 74.5 kg (logged " + today.minusDays(2) + ")"), ctx);
        assertFalse(ctx.contains("80 kg"), ctx);
    }

    @Test
    void emptyNutritionAndWorkoutHistoriesAreNotReportedAsZero() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 70, 170, null)));
        when(goals.findByUser_Id(userId)).thenReturn(Optional.empty());

        String ctx = builder.build(userId, Set.of(Topic.NUTRITION));
        assertTrue(ctx.contains("DAILY TARGETS: unknown"), ctx);
        assertTrue(ctx.contains("no entry logged yet today (unknown, not zero)"), ctx);
        assertTrue(ctx.contains("no entries in the last 7 days"), ctx);
        assertTrue(ctx.contains("does not mean the user ate nothing"), ctx);

        String broad = builder.build(userId);
        assertTrue(broad.contains("PLAN: none saved yet."), broad);
        assertTrue(broad.contains("no sessions recorded in the last 30 days"), broad);
        assertTrue(broad.contains("does not prove the user did not exercise"), broad);
    }

    @Test
    void nutritionShowsTodayProgressAndCaloriesLeftFromRealLogs() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 70, 170, null)));
        when(goals.findByUser_Id(userId)).thenReturn(Optional.of(goal(150, 250, 70, 3000))); // 600+1000+630 = 2230
        when(nutritionLogs.findAllByUser_IdAndLogDateBetween(eq(userId), any(), any())).thenReturn(List.of(
                nutritionLog(today, 100, 150, 40, 1000),                   // 400+600+360 = 1360
                nutritionLog(today.minusDays(1), 120, 200, 60, 2000)));

        String ctx = builder.build(userId, Set.of(Topic.NUTRITION));

        assertTrue(ctx.contains("about 2230 kcal"), ctx);
        assertTrue(ctx.contains("TODAY SO FAR: protein 100/150 g"), ctx);
        assertTrue(ctx.contains("~1360 kcal of ~2230 target (~870 kcal left)"), ctx);
        assertTrue(ctx.contains("- " + today.minusDays(1) + ": protein 120 g"), ctx);
        assertTrue(ctx.contains("individual meals or foods are not available"), ctx);
        assertTrue(ctx.contains("NO ENTRY ON: " + today.minusDays(6)), ctx);
    }

    @Test
    void recentLogsAreBoundedToTheConfiguredWindows() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 70, 170, null)));

        builder.build(userId, Set.of(Topic.NUTRITION, Topic.PROGRESS, Topic.WORKOUT));

        ArgumentCaptor<LocalDate> from = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<LocalDate> to = ArgumentCaptor.forClass(LocalDate.class);
        verify(nutritionLogs).findAllByUser_IdAndLogDateBetween(eq(userId), from.capture(), to.capture());
        assertEquals(today, to.getValue());
        assertEquals(today.minusDays(CoachContextBuilder.NUTRITION_LOG_DAYS - 1L), from.getValue());

        ArgumentCaptor<LocalDate> wFrom = ArgumentCaptor.forClass(LocalDate.class);
        verify(weightLogs).findAllByUser_IdAndLogDateGreaterThanEqualOrderByLogDateAsc(eq(userId), wFrom.capture());
        assertEquals(today.minusDays(CoachContextBuilder.WEIGHT_LOG_DAYS), wFrom.getValue());

        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        verify(workoutLogs).findAllByUser_IdAndPerformedAtGreaterThanEqualOrderByPerformedAtAsc(eq(userId), since.capture());
        long days = ChronoUnit.DAYS.between(since.getValue(), Instant.now());
        assertTrue(days >= CoachContextBuilder.WORKOUT_HISTORY_DAYS - 1 && days <= CoachContextBuilder.WORKOUT_HISTORY_DAYS,
                "workout window was " + days + " days");
    }

    @Test
    void detailedWorkoutsAreCappedAndOlderSessionsOnlyCounted() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 70, 170, null)));
        List<WorkoutLog> rows = new ArrayList<>();
        Instant base = Instant.now().minus(25, ChronoUnit.DAYS);
        for (int i = 0; i < 3; i++) { // old sessions: counted, not detailed
            rows.add(set(UUID.randomUUID(), base.plus(i, ChronoUnit.DAYS), "Old", "Row", 8, 40, 1800));
        }
        Instant recent = Instant.now().minus(30, ChronoUnit.HOURS);
        for (int i = 0; i < 10; i++) { // more than the cap, all inside 7 days (same exercise, 2 sets each)
            UUID s = UUID.randomUUID();
            Instant at = recent.plus(i, ChronoUnit.MINUTES);
            rows.add(set(s, at, "Push", "Bench Press", 8, 60, 3600));
            rows.add(set(s, at, "Push", "Bench Press", 6, 70, 3600));
        }
        stubWorkoutRows(rows);

        String ctx = builder.build(userId, Set.of(Topic.WORKOUT));

        Matcher m = Pattern.compile("(?m)^- \\d{4}-\\d{2}-\\d{2} Push").matcher(ctx);
        int lines = 0;
        while (m.find()) lines++;
        assertEquals(CoachContextBuilder.MAX_SESSIONS, lines, ctx);
        assertTrue(ctx.contains("13 in the last 30 days"), ctx);
        assertTrue(ctx.contains("Bench Press 2 sets, best 6 x 70 kg"), ctx);
        assertTrue(ctx.contains("(60 min)"), ctx);
        assertFalse(ctx.contains("- " + base.atZone(ZoneOffset.UTC).toLocalDate() + " Old"), ctx);
    }

    @Test
    void todaysScheduleComesFromThePlanDayMatchingTodaysWeekday() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 70, 170, null)));
        int todayIdx = (today.getDayOfWeek().getValue() + 1) % 7;
        int otherIdx = (todayIdx + 1) % 7;
        PlanExerciseDto squat = new PlanExerciseDto("e1", "Squat", 0,
                List.of(new PlanSetDto(1, 5, 100), new PlanSetDto(2, 5, 100), new PlanSetDto(3, 5, 100)));
        PlanExerciseDto row = new PlanExerciseDto("e2", "Row", 0, List.of(new PlanSetDto(1, 8, 40)));
        when(plans.findPlan(userId)).thenReturn(Optional.of(new PlanDto("Strength",
                List.of(new PlanDayDto(todayIdx, "Legs", List.of(squat)),
                        new PlanDayDto(otherIdx, "Back", List.of(row))))));

        String ctx = builder.build(userId, Set.of(Topic.WORKOUT));

        assertTrue(ctx.contains("SCHEDULED TODAY (" + today.getDayOfWeek().getDisplayName(
                java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + "): Legs - Squat x3"), ctx);
    }

    @Test
    void nextRequestReflectsChangedDataBecauseNothingIsCached() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 80, 170, null)));
        when(weightLogs.findFirstByUser_IdOrderByLogDateDesc(userId)).thenReturn(Optional.of(weight(today.minusDays(3), 80)));
        String before = builder.build(userId);
        assertTrue(before.contains("weight 80 kg"), before);

        when(weightLogs.findFirstByUser_IdOrderByLogDateDesc(userId)).thenReturn(Optional.of(weight(today, 78.5)));
        when(plans.findPlan(userId)).thenReturn(Optional.of(new PlanDto("New plan", List.of())));
        String after = builder.build(userId);

        assertTrue(after.contains("weight 78.5 kg (logged " + today + ")"), after);
        assertTrue(after.contains("PLAN \"New plan\""), after);
        assertFalse(after.contains("weight 80 kg"), after);
    }

    @Test
    void oneFailingSourceDoesNotFailTheWholeContext() {
        when(profiles.findByUser_Id(userId)).thenReturn(Optional.of(profile("Sara", 70, 170, null)));
        when(nutritionLogs.findAllByUser_IdAndLogDateBetween(eq(userId), any(), any()))
                .thenThrow(new IllegalStateException("db down: secret-detail"));

        String ctx = builder.build(userId, Set.of(Topic.NUTRITION, Topic.WORKOUT));

        assertTrue(ctx.contains("NUTRITION: unavailable right now"), ctx);
        assertTrue(ctx.contains("name Sara"), ctx);
        assertTrue(ctx.contains("WORKOUT") || ctx.contains("PLAN"), ctx);
        assertFalse(ctx.contains("secret-detail"), ctx);
    }

    @Test
    void topicKeywordsCoverConsistencyAndKcalQuestions() {
        assertTrue(CoachContextBuilder.detectTopics("Have I been consistent this week?").contains(Topic.WORKOUT));
        assertTrue(CoachContextBuilder.detectTopics("how many kcal left").contains(Topic.NUTRITION));
        assertTrue(CoachContextBuilder.detectTopics("what did I eat yesterday").contains(Topic.NUTRITION));
    }
}
