package com.ft.forma.service;

import com.ft.forma.dto.ProgressDtos.*;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.entity.progress.WeightLog;
import com.ft.forma.entity.identity.enums.GoalEnum;
import com.ft.forma.entity.workout.WorkoutLog;
import com.ft.forma.entity.workout.WorkoutPlan;
import com.ft.forma.logic.DayCodec;
import com.ft.forma.logic.StatsCalculator;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;
import com.ft.forma.repository.nutrition.NutritionLogRepository;
import com.ft.forma.repository.progress.WeightLogRepository;
import com.ft.forma.repository.workout.WorkoutDayRepository;
import com.ft.forma.repository.workout.WorkoutLogRepository;
import com.ft.forma.repository.workout.WorkoutPlanRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Everything the Progress tab needs, derived from workout_logs, nutrition_logs, profiles and weight_logs. */
@Service
public class ProgressService {

    private static final int MAX_LIFTS = 30;

    private final WorkoutLogRepository workoutLogRepository;
    private final WeightLogRepository weightRepository;
    private final NutritionLogRepository nutritionLogRepository;
    private final NutritionGoalRepository goalRepository;
    private final ProfileRepository profileRepository;
    private final WorkoutPlanRepository planRepository;
    private final WorkoutDayRepository dayRepository;
    private final UserRepository userRepository;
    private final IdempotencyService idempotency;

    public ProgressService(
            WorkoutLogRepository workoutLogRepository,
            WeightLogRepository weightRepository,
            NutritionLogRepository nutritionLogRepository,
            NutritionGoalRepository goalRepository,
            ProfileRepository profileRepository,
            WorkoutPlanRepository planRepository,
            WorkoutDayRepository dayRepository,
            UserRepository userRepository,
            IdempotencyService idempotency
    ) {
        this.workoutLogRepository = workoutLogRepository;
        this.weightRepository = weightRepository;
        this.nutritionLogRepository = nutritionLogRepository;
        this.goalRepository = goalRepository;
        this.profileRepository = profileRepository;
        this.planRepository = planRepository;
        this.dayRepository = dayRepository;
        this.userRepository = userRepository;
        this.idempotency = idempotency;
    }

    // ---- overview ----------------------------------------------------------

    private static final class Best {
        LocalDate date;
        double kg;
        int reps;
    }

    private static final class Lift {
        String name;
        final Map<String, Best> sessions = new HashMap<>();
    }

    @Transactional(readOnly = true)
    public ProgressDto overview(UUID userId, int days, int offsetMinutes) {
        days = Math.max(7, Math.min(730, days));
        int offset = Math.max(-840, Math.min(840, offsetMinutes));
        ZoneOffset zone = ZoneOffset.ofTotalSeconds(offset * 60);

        LocalDate today = LocalDate.now(zone);
        LocalDate monday = DayCodec.mondayOf(today);
        LocalDate prevMonday = monday.minusDays(7);
        LocalDate from = today.minusDays(days);
        LocalDate historyFrom = from.isBefore(prevMonday) ? from : prevMonday;

        Optional<Profile> profile = profileRepository.findByUser_Id(userId);
        Optional<NutritionGoal> goal = goalRepository.findByUser_Id(userId);

        // ---- training ------------------------------------------------------
        Instant since = historyFrom.atStartOfDay(zone).toInstant().minus(1, ChronoUnit.DAYS);
        List<WorkoutLog> rows = workoutLogRepository
                .findAllByUser_IdAndPerformedAtGreaterThanEqualOrderByPerformedAtAsc(userId, since);

        double[] thisWeek = new double[7];
        double[] prevWeek = new double[7];
        Set<LocalDate> trainedThisWeek = new HashSet<>();
        Map<String, Lift> lifts = new HashMap<>();

        for (WorkoutLog row : rows) {
            LocalDate d = StatsCalculator.localDate(row.getLogDate(), row.getPerformedAt(), offset);
            double volume = row.getReps() * row.getWeightKg().doubleValue();

            long fromMonday = ChronoUnit.DAYS.between(monday, d);
            long fromPrev = ChronoUnit.DAYS.between(prevMonday, d);
            if (fromMonday >= 0 && fromMonday < 7) {
                thisWeek[(int) fromMonday] += volume;
                trainedThisWeek.add(d);
            } else if (fromPrev >= 0 && fromPrev < 7) {
                prevWeek[(int) fromPrev] += volume;
            }

            if (d.isBefore(from)) continue;

            Lift lift = lifts.computeIfAbsent(
                    row.getExerciseName().toLowerCase(Locale.ROOT), k -> {
                        Lift l = new Lift();
                        l.name = row.getExerciseName();
                        return l;
                    });
            String sessionKey = row.getSessionId() != null
                    ? row.getSessionId().toString()
                    : row.getPerformedAt() + "|" + row.getWorkoutDayName();
            Best best = lift.sessions.computeIfAbsent(sessionKey, k -> {
                Best b = new Best();
                b.date = d;
                b.kg = -1;
                return b;
            });
            // Best set of the session: heaviest, then most reps.
            double kg = row.getWeightKg().doubleValue();
            if (kg > best.kg || (kg == best.kg && row.getReps() > best.reps)) {
                best.kg = kg;
                best.reps = row.getReps();
            }
        }

        List<LiftDto> liftDtos = new ArrayList<>();
        List<Lift> ordered = new ArrayList<>(lifts.values());
        ordered.sort(Comparator
                .comparingInt((Lift l) -> l.sessions.size()).reversed()
                .thenComparing(l -> l.name));
        for (Lift l : ordered) {
            if (liftDtos.size() == MAX_LIFTS) break;
            List<Best> sessions = new ArrayList<>(l.sessions.values());
            sessions.sort(Comparator.comparing(b -> b.date));
            List<LiftSessionDto> out = new ArrayList<>();
            for (Best b : sessions) {
                out.add(new LiftSessionDto(b.date.atStartOfDay(zone).toInstant(), b.kg, b.reps));
            }
            liftDtos.add(new LiftDto(l.name, out));
        }

        int planned = planRepository.findByUser_Id(userId)
                .map(WorkoutPlan::getId)
                .map(id -> dayRepository.findAllByWorkoutPlan_IdOrderByDayNumberAsc(id).size())
                .orElse(0);

        // ---- body weight ---------------------------------------------------
        List<WeightEntryDto> weights = new ArrayList<>();
        for (WeightLog w : weightRepository
                .findAllByUser_IdAndLogDateGreaterThanEqualOrderByLogDateAsc(userId, from)) {
            weights.add(new WeightEntryDto(
                    w.getLogDate().atStartOfDay(zone).toInstant(),
                    w.getWeightKg().doubleValue()));
        }

        // ---- nutrition, last 7 days (oldest -> newest) ----------------------
        Map<LocalDate, NutritionLog> byDate = new HashMap<>();
        for (NutritionLog n : nutritionLogRepository
                .findAllByUser_IdAndLogDateBetween(userId, today.minusDays(6), today)) {
            byDate.put(n.getLogDate(), n);
        }
        List<Double> calories = new ArrayList<>();
        List<Double> protein = new ArrayList<>();
        List<Double> water = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            NutritionLog n = byDate.get(today.minusDays(i));
            double p = n == null ? 0 : n.getProteinGrams().doubleValue();
            double c = n == null ? 0 : n.getCarbsGrams().doubleValue();
            double f = n == null ? 0 : n.getFatGrams().doubleValue();
            calories.add((double) Math.round(p * 4 + c * 4 + f * 9));
            protein.add(p);
            water.add(n == null ? 0 : n.getWaterMl().doubleValue() / 1000.0);
        }

        double caloriesTarget = goal
                .map(g -> g.getProteinGrams().doubleValue() * 4
                        + g.getCarbsGrams().doubleValue() * 4
                        + g.getFatGrams().doubleValue() * 9)
                .map(v -> (double) Math.round(v))
                .orElse(0.0);

        return new ProgressDto(
                profile.map(Profile::getGoal).orElse(GoalEnum.BUILD_MUSCLE),
                profile.map(Profile::getTargetWeightKg).orElse(null),
                weights,
                boxed(thisWeek),
                boxed(prevWeek),
                planned,
                trainedThisWeek.size(),
                liftDtos,
                caloriesTarget,
                calories,
                goal.map(g -> g.getProteinGrams().doubleValue()).orElse(0.0),
                protein,
                goal.map(g -> g.getWaterMl().doubleValue() / 1000.0).orElse(0.0),
                water
        );
    }

    // ---- weigh-in ----------------------------------------------------------

    /**
     * One weigh-in per day (same date replaces). Profile.weight follows the NEWEST
     * weigh-in, so entering an old date offline never overwrites the current weight.
     */
    @Transactional
    public WeightEntryDto logWeight(UUID userId, WeightRequest r, String key) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Please log in again."));
        return idempotency.once(user, key, "POST /progress/weight", WeightEntryDto.class, () -> {
            BigDecimal kg = BigDecimal.valueOf(r.kg()).setScale(2, RoundingMode.HALF_UP);

            WeightLog log = weightRepository.findByUser_IdAndLogDate(userId, r.date())
                    .orElseGet(() -> new WeightLog(user, r.date(), kg));
            log.setWeightKg(kg);
            weightRepository.save(log);

            weightRepository.findFirstByUser_IdOrderByLogDateDesc(userId)
                    .filter(latest -> latest.getLogDate().equals(r.date()))
                    .flatMap(latest -> profileRepository.findByUser_Id(userId))
                    .ifPresent(p -> p.setWeight(kg.doubleValue()));

            return new WeightEntryDto(r.date().atStartOfDay(ZoneOffset.UTC).toInstant(), kg.doubleValue());
        });
    }

    private static List<Double> boxed(double[] a) {
        List<Double> out = new ArrayList<>(a.length);
        for (double v : a) out.add(Math.round(v * 100.0) / 100.0);
        return out;
    }
}
