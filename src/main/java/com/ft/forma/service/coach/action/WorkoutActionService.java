package com.ft.forma.service.coach.action;

import com.ft.forma.config.JsonSupport;
import com.ft.forma.dto.StructuredDtos.WorkoutActionData;
import com.ft.forma.dto.StructuredDtos.WorkoutDayData;
import com.ft.forma.dto.StructuredDtos.WorkoutExerciseData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.dto.WorkoutDtos.PlanDto;
import com.ft.forma.dto.CoachActionDtos.WorkoutActionExecutionResponse;
import com.ft.forma.entity.coach.action.WorkoutAction;
import com.ft.forma.entity.coach.action.WorkoutActionStatus;
import com.ft.forma.entity.coach.action.WorkoutActionType;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.enums.EquipmentEnum;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.logic.ExerciseCatalog;
import com.ft.forma.logic.ExerciseCatalog.Ex;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.service.PlanEntitlementService;
import com.ft.forma.repository.coach.action.WorkoutActionRepository;
import com.ft.forma.repository.workout.WorkoutPlanRepository;
import com.ft.forma.service.WorkoutPlanService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Creates, reads, and executes user-owned Shafeq workout proposals. */
@Service
public class WorkoutActionService {
    private final WorkoutActionRepository repository;
    private final WorkoutPlanRepository workoutPlans;
    private final WorkoutPlanService workoutPlanService;
    private final UserRepository users;
    private final ProfileRepository profiles;
    private final PlanEntitlementService planEntitlements;
    private final Duration pendingTtl;

    public WorkoutActionService(WorkoutActionRepository repository,
                                WorkoutPlanRepository workoutPlans,
                                WorkoutPlanService workoutPlanService,
                                UserRepository users,
                                ProfileRepository profiles,
                                PlanEntitlementService planEntitlements,
                                @Value("${coach.actions.pending-ttl-hours:24}") long ttlHours) {
        this.repository = repository;
        this.workoutPlans = workoutPlans;
        this.workoutPlanService = workoutPlanService;
        this.users = users;
        this.profiles = profiles;
        this.planEntitlements = planEntitlements;
        this.pendingTtl = Duration.ofHours(Math.max(1, Math.min(168, ttlHours)));
    }

    /** Returns null when a display-only workout widget is not sufficiently specified for execution. */
    @Transactional
    public WorkoutActionData createPending(UUID authenticatedUserId, WorkoutPlanData proposal) {
        if (!isExecutionReady(proposal)
                || !workoutPlans.existsByUser_Id(authenticatedUserId)
                || !isCompatibleWithCurrentEquipment(authenticatedUserId, proposal)) return null;
        Instant now = Instant.now();
        String payload;
        try {
            payload = JsonSupport.MAPPER.writeValueAsString(proposal);
        } catch (Exception e) {
            throw new IllegalStateException("Could not persist validated workout proposal", e);
        }
        WorkoutAction saved = repository.save(new WorkoutAction(authenticatedUserId,
                WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN, payload, now, now.plus(pendingTtl)));
        return toData(saved, proposal);
    }

    /** Retrieves an action only for its owner. Reading also materializes expiration when due. */
    @Transactional
    public WorkoutActionData get(UUID authenticatedUserId, UUID actionId) {
        WorkoutAction action = findOwned(authenticatedUserId, actionId, false);
        expireIfDue(action);
        return toData(action, readPayload(action));
    }

    /**
     * Applies a proposal once. A pessimistic row lock serializes concurrent confirm/reject calls;
     * action status and workout-plan changes share the same database transaction.
     */
    @Transactional
    public WorkoutActionExecutionResponse confirm(UUID authenticatedUserId, UUID actionId) {
        WorkoutAction action = findOwned(authenticatedUserId, actionId, true);

        if (action.getStatus() == WorkoutActionStatus.APPLIED) {
            // Idempotent retry: return current persisted state without applying the proposal again.
            return new WorkoutActionExecutionResponse(toData(action, readPayload(action)),
                    workoutPlanService.getPlan(authenticatedUserId));
        }
        if (action.getStatus() == WorkoutActionStatus.REJECTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This workout proposal was rejected and can no longer be applied.");
        }
        if (action.getStatus() == WorkoutActionStatus.EXPIRED || expireIfDue(action)) {
            return new WorkoutActionExecutionResponse(toData(action, readPayload(action)), null);
        }
        if (action.getActionType() != WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This action type is not supported.");
        }

        WorkoutPlanData proposal = readPayload(action);
        if (!isExecutionReady(proposal)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This workout proposal is no longer valid. Ask Shafeq to generate a new one.");
        }

        // Recheck the caller's current plan after locking the user row. A proposal created while
        // PRO/MAX was active must not remain executable after a downgrade or entitlement change.
        requireCurrentWorkoutEntitlement(authenticatedUserId);

        // Equipment can change after a proposal is created. Revalidate immediately before writes.
        if (!isCompatibleWithCurrentEquipment(authenticatedUserId, proposal)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This workout proposal contains exercises that are not supported by your current equipment.");
        }

        // The service appends to the existing plan; it never replaces existing workouts.
        PlanDto updatedPlan = workoutPlanService.appendAiProposal(authenticatedUserId, proposal);
        action.markApplied(Instant.now());
        return new WorkoutActionExecutionResponse(toData(action, proposal), updatedPlan);
    }

    /** Reject is also idempotent. A rejected/applied action can never be transitioned again. */
    @Transactional
    public WorkoutActionData reject(UUID authenticatedUserId, UUID actionId) {
        WorkoutAction action = findOwned(authenticatedUserId, actionId, true);
        if (action.getStatus() == WorkoutActionStatus.REJECTED) {
            return toData(action, readPayload(action));
        }
        if (action.getStatus() == WorkoutActionStatus.APPLIED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This workout proposal has already been applied.");
        }
        if (action.getStatus() == WorkoutActionStatus.EXPIRED || expireIfDue(action)) {
            return toData(action, readPayload(action));
        }
        action.markRejected();
        return toData(action, readPayload(action));
    }

    private WorkoutAction findOwned(UUID userId, UUID actionId, boolean lock) {
        return (lock
                ? repository.findByIdAndUserIdForUpdate(actionId, userId)
                : repository.findByIdAndUserId(actionId, userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Workout action not found."));
    }

    /** @return true when this call changed PENDING to EXPIRED. */
    private boolean expireIfDue(WorkoutAction action) {
        if (action.getStatus() == WorkoutActionStatus.PENDING
                && !Instant.now().isBefore(action.getExpiresAt())) {
            action.markExpired();
            return true;
        }
        return false;
    }

    private static WorkoutPlanData readPayload(WorkoutAction action) {
        try {
            return JsonSupport.MAPPER.readValue(action.getPayloadJson(), WorkoutPlanData.class);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The stored workout proposal could not be read. Ask Shafeq to generate a new one.");
        }
    }

    private static WorkoutActionData toData(WorkoutAction action, WorkoutPlanData payload) {
        return new WorkoutActionData(action.getId(), action.getActionType().name(),
                action.getStatus().name(), action.getCreatedAt(), action.getExpiresAt(), payload);
    }

    /**
     * Locks the user row before reading the effective plan so a concurrent subscription lifecycle
     * update cannot race the entitlement check and workout mutation. LIMITED remains allowed,
     * matching CoachConversationService's existing feature-access convention.
     */
    private void requireCurrentWorkoutEntitlement(UUID userId) {
        users.lockById(userId).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Please log in again."));
        User user = users.findById(userId).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Please log in again."));
        String planCode = user.getEffectivePlan().name();
        PlanAiEntitlement entitlement = planEntitlements.findEffective(planCode).orElse(null);
        FeatureAccess access = entitlement == null ? null : entitlement.getWorkoutPlanAccess();
        if (access == null || !access.isAllowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Workout plan actions are not available on your current plan.");
        }
    }

    /**
     * Checks both the canonical exercise catalogue and the user's current equipment. When a
     * profile is not yet present, use the same FULL_GYM fallback as WorkoutPlanService.alternatives.
     */
    private boolean isCompatibleWithCurrentEquipment(UUID userId, WorkoutPlanData plan) {
        EquipmentEnum equipment = profiles.findByUser_Id(userId)
                .map(Profile::getEquipment)
                .orElse(EquipmentEnum.FULL_GYM);
        if (equipment == null) equipment = EquipmentEnum.FULL_GYM;

        for (WorkoutDayData day : plan.days()) {
            for (WorkoutExerciseData exercise : day.exercises()) {
                Ex catalogExercise = ExerciseCatalog.byName(exercise.name()).orElse(null);
                if (catalogExercise == null || !ExerciseCatalog.available(catalogExercise, equipment)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Revalidate persisted proposal JSON at execution time; the database is not a trust boundary. */
    private static boolean isExecutionReady(WorkoutPlanData plan) {
        if (plan == null || plan.days() == null || plan.days().isEmpty()) return false;
        Set<Integer> days = new HashSet<>();
        for (WorkoutDayData day : plan.days()) {
            if (day == null || day.dayNumber() == null || day.dayNumber() < 0 || day.dayNumber() > 6
                    || !days.add(day.dayNumber()) || day.exercises() == null || day.exercises().isEmpty()) return false;
            for (WorkoutExerciseData exercise : day.exercises()) {
                if (exercise == null || exercise.name() == null || exercise.name().isBlank()
                        || exercise.name().length() > 100 || exercise.sets() == null
                        || exercise.targetReps() == null || exercise.sets() < 1 || exercise.sets() > 10
                        || exercise.targetReps() < 1 || exercise.targetReps() > 100) return false;
                if (exercise.restSeconds() != null
                        && (exercise.restSeconds() < 0 || exercise.restSeconds() > 3600)) return false;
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
