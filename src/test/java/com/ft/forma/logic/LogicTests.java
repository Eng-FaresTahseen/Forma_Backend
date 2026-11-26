package com.ft.forma.logic;

import com.ft.forma.entity.identity.enums.EquipmentEnum;
import com.ft.forma.entity.identity.enums.ExperienceEnum;
import com.ft.forma.entity.identity.enums.GenderEnum;
import com.ft.forma.entity.identity.enums.GoalEnum;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Plain unit tests (no Spring, no database) for the business rules the app depends on. */
class LogicTests {

    @Test
    void dayCodecMatchesApiNumbering() {
        // 0 = Saturday, 1 = Sunday, 2 = Monday ... 6 = Friday
        int[] iso = {6, 7, 1, 2, 3, 4, 5};
        for (int api = 0; api < 7; api++) {
            assertEquals(api, DayCodec.toServer(iso[api]));
            assertEquals(iso[api], DayCodec.toIso(api));
        }
    }

    @Test
    void streakFollowsTheAppRule() {
        LocalDate today = LocalDate.of(2026, 11, 25);
        assertEquals(0, StatsCalculator.streak(List.of(), today));
        assertEquals(1, StatsCalculator.streak(List.of(today), today));
        assertEquals(1, StatsCalculator.streak(List.of(today.minusDays(2)), today));
        assertEquals(0, StatsCalculator.streak(List.of(today.minusDays(3)), today));
        assertEquals(3, StatsCalculator.streak(
                List.of(today, today.minusDays(2), today.minusDays(4), today.minusDays(8)), today));
    }

    @Test
    void nutritionTargetsAreSane() {
        NutritionCalculator.Targets t = NutritionCalculator.compute(
                GoalEnum.BUILD_MUSCLE, GenderEnum.MALE, LocalDate.of(2002, 5, 14),
                76.5, 178, 4, LocalDate.of(2026, 11, 25));
        assertEquals(153, t.proteinG());
        assertTrue(t.carbsG() > 200 && t.fatG() > 50 && t.waterMl() >= 1500);
    }

    @Test
    void everyGeneratedPlanIsValid() {
        for (GoalEnum g : GoalEnum.values()) {
            for (ExperienceEnum e : ExperienceEnum.values()) {
                for (EquipmentEnum q : EquipmentEnum.values()) {
                    for (int days = 1; days <= 7; days++) {
                        PlanGenerator.GPlan plan = PlanGenerator.generate(g, e, q, days);
                        assertEquals(days, plan.days().size());
                        Set<Integer> dayNumbers = new HashSet<>();
                        for (PlanGenerator.GDay day : plan.days()) {
                            assertTrue(day.dayNumber() >= 0 && day.dayNumber() <= 6);
                            assertTrue(dayNumbers.add(day.dayNumber()));
                            assertTrue(day.exercises().size() >= 2);
                            Set<String> names = new HashSet<>();
                            for (PlanGenerator.GExercise ex : day.exercises()) {
                                ExerciseCatalog.Ex def = ExerciseCatalog.byName(ex.exerciseName()).orElseThrow();
                                assertTrue(ExerciseCatalog.available(def, q));
                                assertTrue(names.add(ex.exerciseName()));
                                assertTrue(ex.sets().get(0).reps() >= 1);
                            }
                        }
                    }
                }
            }
        }
    }
}
