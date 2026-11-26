package com.ft.forma.service;

import com.ft.forma.dto.NutritionDtos.*;
import com.ft.forma.dto.workout.SessionRow;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.logic.StatsCalculator;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;
import com.ft.forma.repository.nutrition.NutritionLogRepository;
import com.ft.forma.repository.workout.WorkoutLogRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * nutrition_logs holds ONE row per user per day. The app sends the day
 * (its own calendar day) with every change; the server never uses "today".
 * Calories are not stored: the app computes 4*protein + 4*carbs + 9*fat.
 */
@Service
public class NutritionService {

    /** Used when an old session has no stored length. */
    private static final long DEFAULT_SESSION_SECONDS = 45 * 60;
    private static final double DEFAULT_BODY_WEIGHT_KG = 70;

    private final NutritionGoalRepository goalRepository;
    private final NutritionLogRepository logRepository;
    private final WorkoutLogRepository workoutLogRepository;
    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final IdempotencyService idempotency;

    public NutritionService(
            NutritionGoalRepository goalRepository,
            NutritionLogRepository logRepository,
            WorkoutLogRepository workoutLogRepository,
            ProfileRepository profileRepository,
            UserRepository userRepository,
            IdempotencyService idempotency
    ) {
        this.goalRepository = goalRepository;
        this.logRepository = logRepository;
        this.workoutLogRepository = workoutLogRepository;
        this.profileRepository = profileRepository;
        this.userRepository = userRepository;
        this.idempotency = idempotency;
    }

    @Transactional(readOnly = true)
    public SummaryDto summary(UUID userId, LocalDate date) {
        NutritionGoal goal = goalRepository.findByUser_Id(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "No nutrition goal yet. Finish onboarding first."));

        DayTotalsDto intake = logRepository.findByUser_IdAndLogDate(userId, date)
                .map(DayTotalsDto::from)
                .orElseGet(DayTotalsDto::zero);

        return new SummaryDto(GoalDto.from(goal), intake, burnedKcal(userId, date));
    }

    /** ADDS macros to the day (creates the row if missing). */
    @Transactional
    public DayTotalsDto addFood(UUID userId, FoodLogRequest r, String key) {
        User user = user(userId);
        return idempotency.once(user, key, "POST /nutrition/logs", DayTotalsDto.class, () -> {
            NutritionLog log = dayOf(user, r.date());
            log.addNutrition(decimal(r.fatG()), decimal(r.carbsG()), decimal(r.proteinG()));
            return DayTotalsDto.from(logRepository.save(log));
        });
    }

    /** Resets the day's macros to 0. Water is kept. */
    @Transactional
    public DayTotalsDto resetFood(UUID userId, LocalDate date, String key) {
        User user = user(userId);
        return idempotency.once(user, key, "DELETE /nutrition/logs", DayTotalsDto.class, () -> {
            Optional<NutritionLog> existing = logRepository.findByUser_IdAndLogDate(userId, date);
            if (existing.isEmpty()) {
                return DayTotalsDto.zero();
            }
            NutritionLog log = existing.get();
            log.resetMacros();
            return DayTotalsDto.from(logRepository.save(log));
        });
    }

    @Transactional
    public DayTotalsDto addWater(UUID userId, WaterRequest r, String key) {
        User user = user(userId);
        return idempotency.once(user, key, "POST /nutrition/water", DayTotalsDto.class, () -> {
            NutritionLog log = dayOf(user, r.date());
            log.addWater(BigDecimal.valueOf(r.amountMl()));
            return DayTotalsDto.from(logRepository.save(log));
        });
    }

    // ---- helpers -----------------------------------------------------------

    private NutritionLog dayOf(User user, LocalDate date) {
        return logRepository.findByUser_IdAndLogDate(user.getId(), date)
                .orElseGet(() -> new NutritionLog(user, date));
    }

    /** MET 5.5 x body weight (kg) x hours of that day's sessions. Not stored. */
    private int burnedKcal(UUID userId, LocalDate date) {
        long seconds = 0;
        for (SessionRow s : workoutLogRepository.sessions(userId)) {
            // offset 0: only used for old rows that have no stored calendar day
            if (StatsCalculator.localDate(s.logDate(), s.performedAt(), 0).equals(date)) {
                seconds += s.durationSeconds() != null && s.durationSeconds() > 0
                        ? s.durationSeconds()
                        : DEFAULT_SESSION_SECONDS;
            }
        }
        if (seconds == 0) return 0;

        double weight = profileRepository.findByUser_Id(userId)
                .map(Profile::getWeight)
                .orElse(DEFAULT_BODY_WEIGHT_KG);
        return StatsCalculator.burnedKcal(weight, seconds);
    }

    private User user(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Please log in again."));
    }

    private static BigDecimal decimal(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }
}
