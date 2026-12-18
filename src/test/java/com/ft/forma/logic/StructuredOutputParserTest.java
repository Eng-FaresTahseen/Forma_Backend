package com.ft.forma.logic;

import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.dto.StructuredDtos.AutoChatData;
import com.ft.forma.dto.StructuredDtos.NutritionPlanData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.dto.StructuredDtos.WorkoutActionData;
import java.time.Instant;
import java.util.UUID;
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
    void autoResponseSupportsMessageAndMultipleStructuredWidgets() {
        String response = """
                {"blocks":[
                  {"type":"MESSAGE","text":"جهزت لك خطتك، ودي تفاصيل التمرين والتغذية."},
                  {"type":"WORKOUT_PLAN","data":{"title":"Strength Plan","goal":"Build strength","days":[
                    {"name":"Day 1","focus":"Full body","exercises":[{"name":"Squat","sets":3,"reps":"8-10","restSeconds":90,"notes":null}]}
                  ],"notes":[]}},
                  {"type":"NUTRITION_PLAN","data":{"title":"Daily Nutrition","caloriesKcal":2000,"proteinGrams":140,"carbsGrams":200,"fatGrams":65,
                    "meals":[{"name":"Breakfast","caloriesKcal":450,"notes":null,"items":[{"food":"Eggs","quantity":2,"unit":"piece","caloriesKcal":140}]}],"notes":[]}}
                ]}
                """;
        var parsed = StructuredOutputParser.parse(ResponseType.AUTO, response);
        assertTrue(parsed.ok(), parsed.errors().toString());
        AutoChatData data = (AutoChatData) parsed.data();
        assertEquals(3, data.blocks().size());
        assertEquals("MESSAGE", data.blocks().get(0).type());
        assertEquals("WORKOUT_PLAN", data.blocks().get(1).type());
        assertEquals("NUTRITION_PLAN", data.blocks().get(2).type());

        String stored = StructuredOutputParser.toJson(data);
        assertNotNull(stored);
        assertEquals(data, StructuredOutputParser.fromJson("AUTO", stored));
        String fallback = StructuredTextRenderer.render(data);
        assertTrue(fallback.contains("جهزت لك خطتك"));
        assertTrue(fallback.contains("Strength Plan"));
        assertTrue(fallback.contains("Daily Nutrition"));
    }

    @Test
    void autoWorkoutParsesBackendWeekdayAndExecutionRepFields() {
        String response = """
                {"blocks":[{"type":"WORKOUT_PLAN","data":{"title":"Push Day","goal":null,
                  "days":[{"name":"Monday - Push","dayNumber":2,"focus":"Chest",
                    "exercises":[{"name":"Bench Press","sets":3,"reps":"8-12","targetReps":8,"restSeconds":90,"notes":null}]}],"notes":[]}}]}
                """;
        var parsed = StructuredOutputParser.parse(ResponseType.AUTO, response);
        assertTrue(parsed.ok(), parsed.errors().toString());
        AutoChatData data = (AutoChatData) parsed.data();
        WorkoutPlanData plan = (WorkoutPlanData) data.blocks().get(0).data();
        assertEquals(2, plan.days().get(0).dayNumber());
        assertEquals(8, plan.days().get(0).exercises().get(0).targetReps());
    }

    @Test
    void persistedAutoResponseRestoresServerCreatedActionMetadata() {
        UUID id = UUID.randomUUID();
        Instant created = Instant.parse("2026-12-18T10:00:00Z");
        Instant expires = created.plusSeconds(3600);
        String stored = """
                {"blocks":[{"type":"MESSAGE","text":"Ready"}],
                 "action":{"id":"%s","type":"ADD_WORKOUT_TO_EXISTING_PLAN","status":"PENDING",
                           "createdAt":"%s","expiresAt":"%s","payload":null}}
                """.formatted(id, created, expires);

        AutoChatData restored = (AutoChatData) StructuredOutputParser.fromJson("AUTO", stored);

        assertNotNull(restored);
        assertNotNull(restored.action());
        assertEquals(id, restored.action().id());
        assertEquals("PENDING", restored.action().status());
        assertEquals(expires, restored.action().expiresAt());
    }

    @Test
    void autoResponseRejectsUnknownOrDuplicateWidgetTypes() {
        assertFalse(StructuredOutputParser.parse(ResponseType.AUTO,
                "{\"blocks\":[{\"type\":\"VIDEO\",\"text\":\"x\"}]}").ok());
        String duplicate = """
                {"blocks":[
                  {"type":"WORKOUT_PLAN","data":{"title":"One","days":[{"name":"D","exercises":[{"name":"Squat"}]}]}},
                  {"type":"WORKOUT_PLAN","data":{"title":"Two","days":[{"name":"D","exercises":[{"name":"Squat"}]}]}}
                ]}
                """;
        assertFalse(StructuredOutputParser.parse(ResponseType.AUTO, duplicate).ok());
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
