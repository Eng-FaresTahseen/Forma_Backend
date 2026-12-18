package com.ft.forma.service.coach.action;

import com.ft.forma.config.JsonSupport;
import com.ft.forma.dto.StructuredDtos.WorkoutDayData;
import com.ft.forma.dto.StructuredDtos.WorkoutExerciseData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.dto.WorkoutDtos.PlanDto;
import com.ft.forma.entity.coach.action.WorkoutAction;
import com.ft.forma.entity.coach.action.WorkoutActionStatus;
import com.ft.forma.entity.coach.action.WorkoutActionType;
import com.ft.forma.repository.coach.action.WorkoutActionRepository;
import com.ft.forma.repository.workout.WorkoutPlanRepository;
import com.ft.forma.service.WorkoutPlanService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkoutActionExecutionTest {

    private final WorkoutActionRepository actions = mock(WorkoutActionRepository.class);
    private final WorkoutPlanRepository plans = mock(WorkoutPlanRepository.class);
    private final WorkoutPlanService workoutPlanService = mock(WorkoutPlanService.class);
    private final WorkoutActionService service = new WorkoutActionService(actions, plans, workoutPlanService, 24);

    private final UUID userId = UUID.randomUUID();
    private final UUID actionId = UUID.randomUUID();
    private WorkoutAction pending;
    private WorkoutPlanData proposal;
    private PlanDto updatedPlan;

    @BeforeEach
    void setUp() throws Exception {
        proposal = validProposal();
        pending = new WorkoutAction(userId, WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN,
                JsonSupport.MAPPER.writeValueAsString(proposal), Instant.now().minusSeconds(30),
                Instant.now().plusSeconds(3600));
        setId(pending, actionId);
        updatedPlan = new PlanDto("My Plan", List.of());
        when(actions.findByIdAndUserIdForUpdate(actionId, userId)).thenReturn(Optional.of(pending));
        when(workoutPlanService.appendAiProposal(userId, proposal)).thenReturn(updatedPlan);
        when(workoutPlanService.getPlan(userId)).thenReturn(updatedPlan);
    }

    @Test
    void confirmationAppliesStoredProposalAndMarksActionApplied() {
        var result = service.confirm(userId, actionId);

        assertEquals(WorkoutActionStatus.APPLIED.name(), result.action().status());
        assertEquals(updatedPlan, result.workoutPlan());
        assertNotNull(pending.getExecutedAt());
        verify(workoutPlanService, times(1)).appendAiProposal(userId, proposal);
    }

    @Test
    void repeatedConfirmationIsIdempotent() {
        service.confirm(userId, actionId);
        var retry = service.confirm(userId, actionId);

        assertEquals(WorkoutActionStatus.APPLIED.name(), retry.action().status());
        verify(workoutPlanService, times(1)).appendAiProposal(userId, proposal);
        verify(workoutPlanService, times(1)).getPlan(userId);
    }

    @Test
    void confirmationOfExpiredActionMarksItExpiredWithoutChangingWorkout() {
        WorkoutAction expired = new WorkoutAction(userId, WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN,
                payload(), Instant.now().minusSeconds(7200), Instant.now().minusSeconds(1));
        setId(expired, actionId);
        when(actions.findByIdAndUserIdForUpdate(actionId, userId)).thenReturn(Optional.of(expired));

        var result = service.confirm(userId, actionId);

        assertEquals(WorkoutActionStatus.EXPIRED.name(), result.action().status());
        assertNull(result.workoutPlan());
        verify(workoutPlanService, never()).appendAiProposal(any(), any());
    }

    @Test
    void rejectionPreventsLaterConfirmation() {
        var rejected = service.reject(userId, actionId);
        assertEquals(WorkoutActionStatus.REJECTED.name(), rejected.status());
        assertThrows(ResponseStatusException.class, () -> service.confirm(userId, actionId));
        verify(workoutPlanService, never()).appendAiProposal(any(), any());
    }

    @Test
    void repeatedRejectionIsIdempotent() {
        service.reject(userId, actionId);
        var retry = service.reject(userId, actionId);

        assertEquals(WorkoutActionStatus.REJECTED.name(), retry.status());
        verify(workoutPlanService, never()).appendAiProposal(any(), any());
    }

    @Test
    void appliedActionCannotBeRejected() {
        pending.markApplied(Instant.now());
        assertThrows(ResponseStatusException.class, () -> service.reject(userId, actionId));
    }

    @Test
    void actionOwnershipIsRequiredAndMissingOrForeignActionIsHiddenAsNotFound() {
        when(actions.findByIdAndUserIdForUpdate(actionId, userId)).thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.confirm(userId, actionId));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(workoutPlanService, never()).appendAiProposal(any(), any());
    }

    @Test
    void getTransitionsExpiredPendingActionToExpired() {
        WorkoutAction expired = new WorkoutAction(userId, WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN,
                payload(), Instant.now().minusSeconds(7200), Instant.now().minusSeconds(1));
        setId(expired, actionId);
        when(actions.findByIdAndUserId(actionId, userId)).thenReturn(Optional.of(expired));

        var result = service.get(userId, actionId);

        assertEquals(WorkoutActionStatus.EXPIRED.name(), result.status());
    }

    @Test
    void confirmationRejectsInvalidStoredPayload() throws Exception {
        WorkoutPlanData invalid = new WorkoutPlanData("Bad", null,
                List.of(new WorkoutDayData("Monday", null,
                        List.of(new WorkoutExerciseData("Bench Press", 3, "8-12", 90, null, 15)), 2)), List.of());
        WorkoutAction corrupt = new WorkoutAction(userId, WorkoutActionType.ADD_WORKOUT_TO_EXISTING_PLAN,
                JsonSupport.MAPPER.writeValueAsString(invalid), Instant.now().minusSeconds(30),
                Instant.now().plusSeconds(3600));
        setId(corrupt, actionId);
        when(actions.findByIdAndUserIdForUpdate(actionId, userId)).thenReturn(Optional.of(corrupt));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.confirm(userId, actionId));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(workoutPlanService, never()).appendAiProposal(any(), any());
    }

    private String payload() {
        try {
            return JsonSupport.MAPPER.writeValueAsString(proposal);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static WorkoutPlanData validProposal() {
        return new WorkoutPlanData("Push Day", "Strength",
                List.of(new WorkoutDayData("Monday - Push", "Chest",
                        List.of(new WorkoutExerciseData("Bench Press", 3, "8-12", 90, null, 8)), 2)), List.of());
    }

    private static void setId(WorkoutAction action, UUID id) {
        try {
            var field = WorkoutAction.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(action, id);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
