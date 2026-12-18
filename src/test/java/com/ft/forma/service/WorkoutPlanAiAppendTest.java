package com.ft.forma.service;

import com.ft.forma.dto.StructuredDtos.WorkoutDayData;
import com.ft.forma.dto.StructuredDtos.WorkoutExerciseData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.workout.WorkoutDay;
import com.ft.forma.entity.workout.WorkoutExercise;
import com.ft.forma.entity.workout.WorkoutPlan;
import com.ft.forma.entity.workout.WorkoutSet;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.workout.WorkoutDayRepository;
import com.ft.forma.repository.workout.WorkoutExerciseRepository;
import com.ft.forma.repository.workout.WorkoutPlanRepository;
import com.ft.forma.repository.workout.WorkoutSetRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkoutPlanAiAppendTest {

    @Test
    void appendsAiExercisesWithoutReplacingExistingPlanData() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID planId = UUID.randomUUID();
        UUID dayId = UUID.randomUUID();
        UUID existingExerciseId = UUID.randomUUID();

        User user = new User("TST00001", "Test User", "hash", "test@example.com");
        setId(user, userId);
        WorkoutPlan plan = new WorkoutPlan(user, "My Existing Plan", "Keep this description");
        setId(plan, planId);
        WorkoutDay day = new WorkoutDay(plan, "Existing Day", 2);
        setId(day, dayId);
        WorkoutExercise existing = new WorkoutExercise(day, "Existing Exercise", 1);
        setId(existing, existingExerciseId);
        existing.addSet(new WorkoutSet(1, 10, BigDecimal.valueOf(20).setScale(2)));

        WorkoutPlanRepository plans = mock(WorkoutPlanRepository.class);
        WorkoutDayRepository days = mock(WorkoutDayRepository.class);
        WorkoutExerciseRepository exercises = mock(WorkoutExerciseRepository.class);
        WorkoutSetRepository sets = mock(WorkoutSetRepository.class);
        ProfileRepository profiles = mock(ProfileRepository.class);
        UserRepository users = mock(UserRepository.class);
        IdempotencyService idempotency = mock(IdempotencyService.class);

        when(plans.findByUser_Id(userId)).thenReturn(Optional.of(plan));
        when(days.findByWorkoutPlan_IdAndDayNumber(planId, 2)).thenReturn(Optional.of(day));

        List<WorkoutExercise> allDayExercises = new ArrayList<>(List.of(existing));
        when(exercises.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(dayId))
                .thenAnswer(invocation -> new ArrayList<>(allDayExercises));
        when(exercises.save(any(WorkoutExercise.class))).thenAnswer(invocation -> {
            WorkoutExercise created = invocation.getArgument(0);
            setId(created, UUID.randomUUID());
            allDayExercises.add(created);
            return created;
        });
        when(exercises.findAllInPlan(planId)).thenAnswer(invocation -> new ArrayList<>(allDayExercises));
        when(days.findAllByWorkoutPlan_IdOrderByDayNumberAsc(planId)).thenReturn(List.of(day));
        when(sets.findAllInPlan(planId)).thenAnswer(invocation -> {
            List<Object[]> rows = new ArrayList<>();
            for (WorkoutExercise exercise : allDayExercises) {
                for (WorkoutSet set : exercise.getSets()) {
                    rows.add(new Object[]{exercise.getId(), set});
                }
            }
            return rows;
        });

        WorkoutPlanService service = new WorkoutPlanService(
                plans, days, exercises, sets, profiles, users, idempotency);

        WorkoutPlanData proposal = new WorkoutPlanData("AI Chest Day", "Strength", List.of(
                new WorkoutDayData("Monday - Chest", "Chest", List.of(
                        new WorkoutExerciseData("Bench Press", 3, "8-12", 90, null, 8)), 2)
        ), List.of());

        var result = service.appendAiProposal(userId, proposal);

        assertEquals("My Existing Plan", result.name(), "The existing plan name must not be overwritten.");
        assertEquals(1, result.days().size());
        assertEquals(2, result.days().get(0).exercises().size());
        assertEquals("Existing Exercise", result.days().get(0).exercises().get(0).exerciseName());

        var added = result.days().get(0).exercises().get(1);
        assertEquals("Bench Press", added.exerciseName());
        assertEquals(2, added.exerciseOrder());
        assertEquals(3, added.sets().size());
        assertTrue(added.sets().stream().allMatch(s -> s.reps() == 8 && s.weightKg() == 0.0));
        assertEquals("Keep this description", plan.getDescription());
    }

    private static void setId(Object target, UUID id) throws Exception {
        var field = target.getClass().getDeclaredField("id");
        field.setAccessible(true);
        field.set(target, id);
    }
}
