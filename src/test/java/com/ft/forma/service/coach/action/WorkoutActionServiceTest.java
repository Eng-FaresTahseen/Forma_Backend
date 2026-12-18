package com.ft.forma.service.coach.action;

import com.ft.forma.dto.StructuredDtos.WorkoutDayData;
import com.ft.forma.dto.StructuredDtos.WorkoutExerciseData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.entity.coach.action.WorkoutAction;
import com.ft.forma.service.WorkoutPlanService;
import com.ft.forma.repository.coach.action.WorkoutActionRepository;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.service.PlanEntitlementService;
import com.ft.forma.repository.workout.WorkoutPlanRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WorkoutActionServiceTest {
    private final WorkoutActionRepository repository = mock(WorkoutActionRepository.class);
    private final WorkoutPlanRepository workoutPlans = mock(WorkoutPlanRepository.class);
    private final WorkoutPlanService workoutPlanService = mock(WorkoutPlanService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final PlanEntitlementService planEntitlements = mock(PlanEntitlementService.class);
    private final WorkoutActionService service = new WorkoutActionService(
            repository, workoutPlans, workoutPlanService, users, profiles, planEntitlements, 24);

    @Test
    void createsPendingActionForCompleteExecutableProposal() {
        when(repository.save(any(WorkoutAction.class))).thenAnswer(invocation -> {
            WorkoutAction action = invocation.getArgument(0);
            // Simulate the database-generated identifier.
            try {
                var field = WorkoutAction.class.getDeclaredField("id");
                field.setAccessible(true);
                field.set(action, UUID.randomUUID());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            return action;
        });
        when(workoutPlans.existsByUser_Id(any())).thenReturn(true);
        WorkoutPlanData proposal = validProposal();

        var result = service.createPending(UUID.randomUUID(), proposal);

        assertNotNull(result);
        assertEquals("ADD_WORKOUT_TO_EXISTING_PLAN", result.type());
        assertEquals("PENDING", result.status());
        assertEquals(proposal, result.payload());
        assertTrue(result.expiresAt().isAfter(result.createdAt()));
    }

    @Test
    void doesNotPersistProposalWithoutDayOrExecutionReps() {
        WorkoutPlanData proposal = new WorkoutPlanData("Push", null,
                List.of(new WorkoutDayData("Push", null,
                        List.of(new WorkoutExerciseData("Barbell Bench Press", 3, "8-12", 90, null)))), List.of());

        when(workoutPlans.existsByUser_Id(any())).thenReturn(true);
        assertNull(service.createPending(UUID.randomUUID(), proposal));
        verify(repository, never()).save(any());
    }

    @Test
    void doesNotCreateAddActionWhenUserHasNoExistingWorkoutPlan() {
        when(workoutPlans.existsByUser_Id(any())).thenReturn(false);
        assertNull(service.createPending(UUID.randomUUID(), validProposal()));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsTargetRepsOutsideDisplayedRange() {
        WorkoutPlanData proposal = new WorkoutPlanData("Push", null,
                List.of(new WorkoutDayData("Push", null,
                        List.of(new WorkoutExerciseData("Bench Press", 3, "8-12", 90, null, 15)), 2)), List.of());

        when(workoutPlans.existsByUser_Id(any())).thenReturn(true);
        assertNull(service.createPending(UUID.randomUUID(), proposal));
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsDuplicateWeekdayAssignments() {
        WorkoutPlanData proposal = new WorkoutPlanData("Split", null, List.of(
                new WorkoutDayData("Push", null, List.of(exercise()), 2),
                new WorkoutDayData("Pull", null, List.of(exercise()), 2)), List.of());

        when(workoutPlans.existsByUser_Id(any())).thenReturn(true);
        assertNull(service.createPending(UUID.randomUUID(), proposal));
        verify(repository, never()).save(any());
    }


    @Test
    void doesNotPersistExerciseUnsupportedByCurrentEquipment() {
        UUID userId = UUID.randomUUID();
        when(workoutPlans.existsByUser_Id(userId)).thenReturn(true);
        com.ft.forma.entity.identity.Profile profile = mock(com.ft.forma.entity.identity.Profile.class);
        when(profile.getEquipment()).thenReturn(com.ft.forma.entity.identity.enums.EquipmentEnum.DUMBBELLS);
        when(profiles.findByUser_Id(userId)).thenReturn(java.util.Optional.of(profile));

        assertNull(service.createPending(userId, validProposal()));
        verify(repository, never()).save(any());
    }

    private static WorkoutPlanData validProposal() {
        return new WorkoutPlanData("Push", null,
                List.of(new WorkoutDayData("Monday - Push", "Chest", List.of(exercise()), 2)), List.of());
    }

    private static WorkoutExerciseData exercise() {
        return new WorkoutExerciseData("Barbell Bench Press", 3, "8-12", 90, null, 8);
    }
}
