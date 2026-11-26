package com.ft.forma.service;

import com.ft.forma.dto.WorkoutDtos.*;
import com.ft.forma.dto.workout.SessionRow;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.social.PointEvent;
import com.ft.forma.entity.workout.WorkoutLog;
import com.ft.forma.entity.workout.WorkoutPlan;
import com.ft.forma.logic.DayCodec;
import com.ft.forma.logic.ExerciseCatalog;
import com.ft.forma.logic.StatsCalculator;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.social.PointEventRepository;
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
import java.util.*;

/** Finished sessions (one workout_logs row per set) and the stats derived from them. */
@Service
public class WorkoutLogService {

    private static final int POINTS_PER_WORKOUT = 10;
    private static final int POINTS_PER_PR = 5;

    private final WorkoutLogRepository logRepository;
    private final WorkoutPlanRepository planRepository;
    private final PointEventRepository pointRepository;
    private final UserRepository userRepository;
    private final IdempotencyService idempotency;

    public WorkoutLogService(
            WorkoutLogRepository logRepository,
            WorkoutPlanRepository planRepository,
            PointEventRepository pointRepository,
            UserRepository userRepository,
            IdempotencyService idempotency
    ) {
        this.logRepository = logRepository;
        this.planRepository = planRepository;
        this.pointRepository = pointRepository;
        this.userRepository = userRepository;
        this.idempotency = idempotency;
    }

    /**
     * Saves a finished session. performedAt is the REAL moment the workout ended
     * (it can be days old when it was done offline). Points for the Gym Crew
     * leaderboard are awarded in the same transaction.
     */
    @Transactional
    public LogResultDto save(UUID userId, SessionLogRequest r, String key) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Please log in again."));
        return idempotency.once(user, key, "POST /workout/logs", LogResultDto.class,
                () -> doSave(user, r));
    }

    private LogResultDto doSave(User user, SessionLogRequest r) {
        UUID userId = user.getId();

        String planName = planRepository.findByUser_Id(userId)
                .map(WorkoutPlan::getName)
                .orElse("Workout");

        Instant now = Instant.now();
        Instant performedAt = r.performedAt().isAfter(now) ? now : r.performedAt();
        LocalDate date = r.date() != null
                ? r.date()
                : performedAt.atOffset(ZoneOffset.UTC).toLocalDate();
        int duration = r.durationSeconds() == null ? 0 : r.durationSeconds();

        UUID sessionId = UUID.randomUUID();
        String dayName = r.workoutDayName().trim();

        List<WorkoutLog> rows = new ArrayList<>();
        List<String> newPrs = new ArrayList<>();
        double volume = 0;
        int exerciseOrder = 0;

        for (LoggedExerciseInput ex : r.exercises()) {
            List<LoggedSetInput> done = new ArrayList<>();
            for (LoggedSetInput s : ex.sets()) {
                if (s.reps() >= 1) done.add(s); // a 0-rep set is not a set
            }
            if (done.isEmpty()) continue;

            exerciseOrder++;
            String name = ExerciseCatalog.byName(ex.exerciseName())
                    .map(ExerciseCatalog.Ex::name)
                    .orElse(ex.exerciseName().trim());

            // A record = heavier than anything lifted before. A first-ever lift and
            // body-weight work (0 kg) are never records (same rule as the app).
            double top = 0;
            for (LoggedSetInput s : done) top = Math.max(top, s.weightKg());
            if (top > 0) {
                BigDecimal previous = logRepository.maxWeight(userId, name);
                if (previous != null && top > previous.doubleValue() && !newPrs.contains(name)) {
                    newPrs.add(name);
                }
            }

            int setNumber = 0;
            for (LoggedSetInput s : done) {
                setNumber++;
                WorkoutLog row = new WorkoutLog(
                        user, planName, dayName, name,
                        exerciseOrder, setNumber, s.reps(),
                        BigDecimal.valueOf(s.weightKg()).setScale(2, RoundingMode.HALF_UP),
                        performedAt
                );
                row.markSession(sessionId, duration, date);
                rows.add(row);
                volume += s.reps() * s.weightKg();
            }
        }

        if (rows.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Nothing to save: no completed sets.");
        }

        logRepository.saveAll(rows);

        pointRepository.save(new PointEvent(
                user,
                POINTS_PER_WORKOUT + POINTS_PER_PR * newPrs.size(),
                "workout:" + sessionId
        ));

        // Streak as of the most recent session day (an old offline session must not
        // be judged against a "today" the server cannot know).
        Set<LocalDate> days = new HashSet<>();
        for (SessionRow s : logRepository.sessions(userId)) {
            days.add(StatsCalculator.localDate(s.logDate(), s.performedAt(), 0));
        }
        LocalDate latest = Collections.max(days);

        return new LogResultDto(
                Math.round(volume * 100.0) / 100.0,
                rows.size(),
                duration,
                newPrs,
                StatsCalculator.streak(days, latest)
        );
    }

    /** Streak, total workouts and the weekdays trained this week (Monday..Sunday). */
    @Transactional(readOnly = true)
    public StatsDto stats(UUID userId, int offsetMinutes) {
        int offset = Math.max(-840, Math.min(840, offsetMinutes));
        LocalDate today = LocalDate.now(ZoneOffset.ofTotalSeconds(offset * 60));
        LocalDate monday = DayCodec.mondayOf(today);
        LocalDate sunday = monday.plusDays(6);

        List<SessionRow> sessions = logRepository.sessions(userId);

        TreeSet<LocalDate> days = new TreeSet<>();
        for (SessionRow s : sessions) {
            days.add(StatsCalculator.localDate(s.logDate(), s.performedAt(), offset));
        }

        SortedSet<Integer> weekDays = new TreeSet<>();
        for (LocalDate d : days) {
            if (!d.isBefore(monday) && !d.isAfter(sunday)) {
                weekDays.add(DayCodec.toServer(d));
            }
        }

        String last = days.isEmpty() ? null : days.last().toString();

        return new StatsDto(
                StatsCalculator.streak(days, today),
                sessions.size(),
                new ArrayList<>(weekDays),
                last
        );
    }
}
