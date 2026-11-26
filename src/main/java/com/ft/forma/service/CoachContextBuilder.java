package com.ft.forma.service;

import com.ft.forma.dto.WorkoutDtos.PlanDayDto;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.workout.WorkoutLog;
import com.ft.forma.logic.StatsCalculator;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;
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
 * Builds the text the coach is told about the user: profile, goal, plan and the
 * latest sessions. Runs in its own short read-only transaction so the database
 * connection is released before the (slow) AI call.
 */
@Component
public class CoachContextBuilder {

    private static final String[] DAY_NAMES =
            {"Saturday", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday"};
    private static final int MAX_SESSIONS = 5;

    private final ProfileRepository profileRepository;
    private final NutritionGoalRepository goalRepository;
    private final WorkoutLogRepository logRepository;
    private final WorkoutPlanService planService;

    public CoachContextBuilder(
            ProfileRepository profileRepository,
            NutritionGoalRepository goalRepository,
            WorkoutLogRepository logRepository,
            WorkoutPlanService planService
    ) {
        this.profileRepository = profileRepository;
        this.goalRepository = goalRepository;
        this.logRepository = logRepository;
        this.planService = planService;
    }

    @Transactional(readOnly = true)
    public String build(UUID userId) {
        StringBuilder sb = new StringBuilder();

        profileRepository.findByUser_Id(userId).ifPresent(p -> sb
                .append("PROFILE: goal ").append(p.getGoal())
                .append(", ").append(p.getGender())
                .append(", age ").append(Period.between(p.getBirthDate(), LocalDate.now(ZoneOffset.UTC)).getYears())
                .append(", ").append(Math.round(p.getWeight())).append(" kg, ")
                .append(Math.round(p.getHeight())).append(" cm, trains ")
                .append(p.getDaysPerWeek()).append(" days/week, ")
                .append(p.getExperience()).append(", equipment ").append(p.getEquipment())
                .append(".\n"));

        goalRepository.findByUser_Id(userId).ifPresent(g -> sb
                .append("DAILY TARGETS: protein ").append(g.getProteinGrams().intValue())
                .append(" g, carbs ").append(g.getCarbsGrams().intValue())
                .append(" g, fat ").append(g.getFatGrams().intValue())
                .append(" g, water ").append(g.getWaterMl().intValue()).append(" ml.\n"));

        planService.findPlan(userId).ifPresent(plan -> {
            sb.append("PLAN \"").append(plan.name()).append("\":\n");
            for (PlanDayDto d : plan.days()) {
                sb.append("- ").append(DAY_NAMES[d.dayNumber()]).append(" (").append(d.name()).append("): ");
                StringJoiner j = new StringJoiner(", ");
                d.exercises().forEach(e -> j.add(e.exerciseName() + " x" + e.sets().size()));
                sb.append(j).append('\n');
            }
        });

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
        return sb.toString();
    }

    private static String trim(double kg) {
        return kg == Math.floor(kg) ? String.valueOf((long) kg) : String.valueOf(kg);
    }
}
