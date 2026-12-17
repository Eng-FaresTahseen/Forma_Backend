package com.ft.forma.logic;

import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.dto.StructuredDtos.FoodAnalysisData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** FOOD_ANALYSIS validation, totals and rendering (pure logic, no Spring). */
class FoodAnalysisParserTest {

    private static final String VALID = """
            Here you go:
            ```json
            {"summary":"Chicken with rice",
             "items":[
               {"name":"Grilled chicken","portionDescription":"1 breast","portionAmount":150,"portionUnit":"g",
                "caloriesKcal":240,"proteinG":45,"carbsG":0,"fatG":5},
               {"name":"White rice","portionAmount":"180","portionUnit":"g","caloriesKcal":230,
                "proteinG":4,"carbsG":50,"fatG":0.5}],
             "totals":{"caloriesKcal":99999},
             "assumptions":["Cooked without much oil"],
             "uncertainties":["Weight of the portions"],
             "confidence":"medium"}
            ```
            """;

    @Test
    void validAnswerIsParsedAndTotalsAreComputedByTheServer() {
        var p = StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, VALID);
        assertTrue(p.ok(), p.errors().toString());
        FoodAnalysisData d = (FoodAnalysisData) p.data();
        assertTrue(d.isEstimate());
        assertEquals(2, d.items().size());
        assertEquals(180.0, d.items().get(1).portionAmount());
        assertEquals(470, d.totals().caloriesKcal(), "the model's own totals must be ignored");
        assertEquals(49.0, d.totals().proteinG());
        assertEquals(50.0, d.totals().carbsG());
        assertEquals(5.5, d.totals().fatG());
        assertEquals("MEDIUM", d.confidence());
    }

    @Test
    void unknownNumbersStayNull() {
        var p = StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS,
                "{\"items\":[{\"name\":\"Soup\"}],\"uncertainties\":[\"Hidden ingredients\"]}");
        assertTrue(p.ok(), p.errors().toString());
        FoodAnalysisData d = (FoodAnalysisData) p.data();
        assertNull(d.items().get(0).caloriesKcal());
        assertNull(d.totals().caloriesKcal());
        assertNull(d.confidence());
    }

    @Test
    void emptyItemsAreAcceptedOnlyWhenNoFoodIsExplained() {
        var p = StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS,
                "{\"items\":[],\"uncertainties\":[\"No food is visible in this photo\"]}");
        assertTrue(p.ok(), p.errors().toString());
        FoodAnalysisData d = (FoodAnalysisData) p.data();
        assertTrue(d.items().isEmpty());
        assertNull(d.totals().caloriesKcal());
        String rendered = StructuredTextRenderer.render(d);
        assertTrue(rendered.contains("couldn't identify any food"));
        assertFalse(rendered.contains("0 kcal"));

        var unexplained = StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS,
                "{\"items\":[]}");
        assertFalse(unexplained.ok());
    }

    @Test
    void anAnswerWithoutAnyAssumptionIsRejected() {
        var p = StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, "{\"items\":[{\"name\":\"Apple\"}]}");
        assertFalse(p.ok());
        assertTrue(p.errors().get(0).contains("assumptions"));
    }

    @Test
    void implausibleOrInconsistentNumbersAreRejected() {
        String hugeKcal = "{\"items\":[{\"name\":\"X\",\"caloriesKcal\":9000}],\"assumptions\":[\"a\"]}";
        assertFalse(StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, hugeKcal).ok());
        String mismatch = "{\"items\":[{\"name\":\"X\",\"caloriesKcal\":100,\"proteinG\":50,\"carbsG\":50,\"fatG\":50}],"
                + "\"assumptions\":[\"a\"]}";
        assertFalse(StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, mismatch).ok());
        String negative = "{\"items\":[{\"name\":\"X\",\"proteinG\":-3}],\"assumptions\":[\"a\"]}";
        assertFalse(StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, negative).ok());
    }

    @Test
    void anAmountNeedsItsUnit() {
        String raw = "{\"items\":[{\"name\":\"Rice\",\"portionAmount\":100}],\"assumptions\":[\"a\"]}";
        assertFalse(StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, raw).ok());
    }

    @Test
    void malformedAnswerIsRejected() {
        assertFalse(StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, "I cannot see the photo").ok());
        assertFalse(StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, "{\"items\": [").ok());
    }

    @Test
    void storedJsonRoundTripsAndTheRendererSaysItIsAnEstimate() {
        FoodAnalysisData d = (FoodAnalysisData) StructuredOutputParser.parse(ResponseType.FOOD_ANALYSIS, VALID).data();
        String json = StructuredOutputParser.toJson(d);
        assertEquals(d, StructuredOutputParser.fromJson("FOOD_ANALYSIS", json));

        String text = StructuredTextRenderer.render(d);
        assertTrue(text.contains("not a measurement"));
        assertTrue(text.contains("about 470 kcal"));
        assertTrue(text.contains("Weight of the portions"));
        assertFalse(text.contains("*"), "plain text only");
    }
}
