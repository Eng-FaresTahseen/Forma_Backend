package com.ft.forma.service.coach.action;

import com.ft.forma.config.JsonSupport;
import com.ft.forma.dto.StructuredDtos.WorkoutActionData;
import com.ft.forma.dto.StructuredDtos.WorkoutDayData;
import com.ft.forma.dto.StructuredDtos.WorkoutExerciseData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.entity.coach.action.WorkoutAction;
import com.ft.forma.entity.coach.action.WorkoutActionType;
import com.ft.forma.repository.coach.action.WorkoutActionRepository;
import com.ft.forma.repository.workout.WorkoutPlanRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Creates validated, user-owned proposals only. This service never modifies workout-plan tables. */
@Service
public class WorkoutActionService {
    private final WorkoutActionRepository repository;
    private final WorkoutPlanRepository workoutPlans;
    private final Duration pendingTtl;

    public WorkoutActionService(WorkoutActionRepository repository, WorkoutPlanRepository workoutPlans,
                                @Value("${coach.actions.pending-ttl-hours:24}") long ttlHours) {
        this.repository = repository;
        this.workoutPlans = workoutPlans;
        this.pendingTtl = Duration.ofHours(Math.max(1, Math.min(168, ttlHours)));
    }

    /** Returns null when a display-only workout widget is not sufficiently specified for execution. */
    @Transactional
    public WorkoutActionData createPending(UUID authenticatedUserId, WorkoutPlanData proposal) {
        if (!isExecutionReady(proposal) || !workoutPlans.existsByUser_Id(authenticatedUserId)) return null;
        Instant now = Instant.now();
        String payload;
        try {
            payload = JsonSupport.MAPPER.writeValueAsString(proposal);
        } catch (Exception e) {
            throw new IllegalStateException("Could not persist validated workout proposal", e);
        }
        WorkoutAction saved = repository.save(new WorkoutAction(authenticatedUserId,
                WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN, payload, now, now.plus(pendingTtl)));
        return new WorkoutActionData(saved.getId(), saved.getActionType().name(), saved.getStatus().name(),
                saved.getCreatedAt(), saved.getExpiresAt(), proposal);
    }

    private static boolean isExecutionReady(WorkoutPlanData plan) {
        if (plan == null || plan.days() == null || plan.days().isEmpty()) return false;
        Set<Integer> days = new HashSet<>();
        for (WorkoutDayData day : plan.days()) {
            if (day == null || day.dayNumber() == null || day.dayNumber() < 0 || day.dayNumber() > 6
                    || !days.add(day.dayNumber()) || day.exercises() == null || day.exercises().isEmpty()) return false;
            for (WorkoutExerciseData exercise : day.exercises()) {
                if (exercise == null || exercise.name() == null || exercise.name().isBlank()
                        || exercise.sets() == null || exercise.targetReps() == null
                        || exercise.sets() < 1 || exercise.sets() > 10
                        || exercise.targetReps() < 1 || exercise.targetReps() > 100) return false;
                if (exercise.reps() != null && !exercise.reps().isBlank()
                        && !targetFitsRange(exercise.reps(), exercise.targetReps())) return false;
            }
        }
        return true;
    }

    private static boolean targetFitsRange(String reps, int target) {
        String value = reps.trim();
        try {
            int exact = Integer.parseInt(value);
            return target == exact;
        } catch (NumberFormatException ignored) { }
        String[] range = value.split("[-–—]", -1);
        if (range.length != 2) return false;
        try {
            int min = Integer.parseInt(range[0].trim());
            int max = Integer.parseInt(range[1].trim());
            return min > 0 && max >= min && target >= min && target <= max;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }
}
