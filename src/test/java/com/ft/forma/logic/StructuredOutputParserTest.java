package com.ft.forma.logic;

import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.dto.StructuredDtos.NutritionPlanData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Validation of model-produced plans (pure logic, no Spring). */
class StructuredOutputParserTest {

    private static final String WORKOUT = """
            Sure! ```json
            {"title":"Push Pull","goal":null,"days":[{"name":"Day 1","focus":"Push","exercises":[
              {"name":"Bench press","sets":3,"reps":"8-12","restSeconds":90,"notes":null},
              {"name":"Dips","sets":"3","reps":10}]}],"notes":["Warm up first"]}
            ```
            """;

    @Test
    void validWorkoutIsParsedEvenInsideCodeFences() {
        var p = StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN, WORKOUT);
        assertTrue(p.ok(), p.errors().toString());
        WorkoutPlanData w = (WorkoutPlanData) p.data();
        assertEquals("Push Pull", w.title());
        assertNull(w.goal());
        assertEquals(2, w.days().get(0).exercises().size());
        assertEquals(3, w.days().get(0).exercises().get(1).sets());
        assertEquals("10", w.days().get(0).exercises().get(1).reps());
        assertNull(w.days().get(0).exercises().get(1).restSeconds());
    }

    @Test
    void unknownValuesStayNullInsteadOfBeingInvented() {
        var p = StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN,
                "{\"title\":\"T\",\"days\":[{\"name\":\"D\",\"exercises\":[{\"name\":\"Squat\"}]}]}");
        assertTrue(p.ok(), p.errors().toString());
        var e = ((WorkoutPlanData) p.data()).days().get(0).exercises().get(0);
        assertNull(e.sets());
        assertNull(e.reps());
        assertNull(e.restSeconds());
    }

    @Test
    void badShapesAreRejectedWithReadableProblems() {
        assertFalse(StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN, "no json here").ok());
        assertFalse(StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN, "{\"title\":\"T\",\"days\":[]}").ok());
        var p = StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN,
                "{\"title\":\"T\",\"days\":[{\"name\":\"D\",\"exercises\":[{\"name\":\"Squat\",\"sets\":99}]}]}");
        assertFalse(p.ok());
        assertNull(p.data());
        assertTrue(p.errors().get(0).contains("sets"));
    }

    @Test
    void nutritionNeedsUnitsAndConsistentCalories() {
        String ok = "{\"title\":\"Cut\",\"caloriesKcal\":2000,\"proteinGrams\":150,\"carbsGrams\":200,\"fatGrams\":67,"
                + "\"meals\":[{\"name\":\"Breakfast\",\"items\":[{\"food\":\"Oats\",\"quantity\":80,\"unit\":\"g\"}]}]}";
        var p = StructuredOutputParser.parse(ResponseType.NUTRITION_PLAN, ok);
        assertTrue(p.ok(), p.errors().toString());
        assertEquals(2000, ((NutritionPlanData) p.data()).caloriesKcal());

        String noUnit = ok.replace(",\"unit\":\"g\"", "");
        assertFalse(StructuredOutputParser.parse(ResponseType.NUTRITION_PLAN, noUnit).ok());

        String mismatch = ok.replace("\"caloriesKcal\":2000", "\"caloriesKcal\":900");
        assertFalse(StructuredOutputParser.parse(ResponseType.NUTRITION_PLAN, mismatch).ok());
    }

    @Test
    void validatedDataRoundTripsThroughStorage() {
        var p = StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN, WORKOUT);
        String json = StructuredOutputParser.toJson(p.data());
        assertNotNull(json);
        assertEquals(p.data(), StructuredOutputParser.fromJson("WORKOUT_PLAN", json));
        assertNull(StructuredOutputParser.fromJson("TEXT", json));
    }

    @Test
    void renderedTextIsPlainAndReadable() {
        var p = StructuredOutputParser.parse(ResponseType.WORKOUT_PLAN, WORKOUT);
        String text = StructuredTextRenderer.render(p.data());
        assertTrue(text.startsWith("Push Pull"));
        assertTrue(text.contains("Bench press: 3 x 8-12, rest 90 s"));
        assertFalse(text.contains("```"));
    }
}
