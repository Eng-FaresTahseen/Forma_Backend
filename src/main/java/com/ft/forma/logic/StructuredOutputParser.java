package com.ft.forma.logic;

import com.fasterxml.jackson.databind.JsonNode;
import com.ft.forma.config.JsonSupport;
import com.ft.forma.dto.CoachData;
import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.dto.StructuredDtos.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the text a model produced into a validated structured answer. Nothing a model says is
 * trusted: the JSON is parsed, every field is type- and range-checked and anything unknown stays
 * null (never invented). The result is built from the checked values, not from the raw JSON.
 * Pure logic (no Spring, no network).
 */
public final class StructuredOutputParser {

    private StructuredOutputParser() {}

    private static final int MAX_ERRORS = 8;

    /** data is null when errors is not empty. */
    public record Parsed(CoachData data, List<String> errors) {
        public boolean ok() { return data != null && errors.isEmpty(); }
    }

    public static Parsed parse(ResponseType type, String raw) {
        List<String> errors = new ArrayList<>();
        JsonNode root = readRoot(raw, errors);
        if (root == null) return new Parsed(null, errors);

        CoachData data;
        if (type == ResponseType.AUTO) {
            data = auto(root, errors);
        } else if (type == ResponseType.WORKOUT_PLAN) {
            data = workout(root, errors);
        } else if (type == ResponseType.NUTRITION_PLAN) {
            data = nutrition(root, errors);
        } else if (type == ResponseType.FOOD_ANALYSIS) {
            data = foodAnalysis(root, errors);
        } else {
            errors.add("unsupported response type");
            data = null;
        }
        if (!errors.isEmpty()) return new Parsed(null, errors);
        return new Parsed(data, errors);
    }

    /** JSON of a validated answer, for storing. */
    public static String toJson(CoachData data) {
        try {
            return JsonSupport.MAPPER.writeValueAsString(data);
        } catch (Exception e) {
            return null;
        }
    }

    /** Reads back something {@link #toJson} stored. Returns null when it cannot be read. */
    public static CoachData fromJson(String type, String json) {
        if (json == null || json.isBlank() || type == null) return null;
        try {
            if (ResponseType.AUTO.name().equals(type)) {
                Parsed parsed = parse(ResponseType.AUTO, json);
                if (!parsed.ok() || !(parsed.data() instanceof AutoChatData auto)) return null;
                JsonNode root = JsonSupport.MAPPER.readTree(json);
                JsonNode actionNode = root.path("action");
                if (actionNode.isObject()) {
                    WorkoutActionData action = JsonSupport.MAPPER.treeToValue(actionNode, WorkoutActionData.class);
                    return new AutoChatData(auto.blocks(), action);
                }
                return auto;
            }
            if (ResponseType.WORKOUT_PLAN.name().equals(type)) {
                JsonNode root = JsonSupport.MAPPER.readTree(json);
                JsonNode planNode = root.deepCopy();
                if (planNode.isObject()) ((com.fasterxml.jackson.databind.node.ObjectNode) planNode).remove("action");
                WorkoutPlanData plan = JsonSupport.MAPPER.treeToValue(planNode, WorkoutPlanData.class);
                JsonNode actionNode = root.path("action");
                if (actionNode.isObject()) {
                    WorkoutActionData action = JsonSupport.MAPPER.treeToValue(actionNode, WorkoutActionData.class);
                    return new ActionableWorkoutPlanData(plan, action);
                }
                return plan;
            }
            if (ResponseType.NUTRITION_PLAN.name().equals(type)) {
                return JsonSupport.MAPPER.readValue(json, NutritionPlanData.class);
            }
            if (ResponseType.FOOD_ANALYSIS.name().equals(type)) {
                return JsonSupport.MAPPER.readValue(json, FoodAnalysisData.class);
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    // ---------------------------------------------------------------- JSON extraction

    /** The first '{' to the last '}' (models sometimes add a sentence or code fences around the JSON). */
    static String extractJson(String raw) {
        if (raw == null) return null;
        int a = raw.indexOf('{');
        int b = raw.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        return raw.substring(a, b + 1);
    }

    private static JsonNode readRoot(String raw, List<String> errors) {
        String json = extractJson(raw);
        if (json == null) {
            errors.add("the answer contains no JSON object");
            return null;
        }
        try {
            JsonNode n = JsonSupport.MAPPER.readTree(json);
            if (n == null || !n.isObject()) {
                errors.add("the top level must be a JSON object");
                return null;
            }
            return n;
        } catch (Exception e) {
            errors.add("the answer is not valid JSON");
            return null;
        }
    }

    // ---------------------------------------------------------------- AUTO chat components

    private static AutoChatData auto(JsonNode root, List<String> errors) {
        JsonNode blocksNode = root.path("blocks");
        if (!blocksNode.isArray() || blocksNode.size() < 1 || blocksNode.size() > 4) {
            error(errors, "blocks must be a list of 1 to 4 components");
            return null;
        }
        List<ChatContentBlock> blocks = new ArrayList<>();
        boolean hasWorkout = false;
        boolean hasNutrition = false;
        int index = 0;
        for (JsonNode block : blocksNode) {
            String path = "blocks[" + index + "]";
            if (!block.isObject()) {
                error(errors, path + " must be an object");
                index++;
                continue;
            }
            String type = block.path("type").asText("").trim().toUpperCase(java.util.Locale.ROOT);
            switch (type) {
                case "MESSAGE" -> {
                    String text = text(block, "text", 1200, true, path, errors);
                    if (text != null && !text.isBlank()) blocks.add(new ChatContentBlock("MESSAGE", text, null));
                }
                case "WORKOUT_PLAN" -> {
                    if (hasWorkout) {
                        error(errors, path + " duplicates WORKOUT_PLAN");
                    } else {
                        hasWorkout = true;
                        JsonNode dataNode = block.path("data");
                        if (!dataNode.isObject()) {
                            error(errors, path + ".data must be an object");
                        } else {
                            List<String> nested = new ArrayList<>();
                            WorkoutPlanData plan = workout(dataNode, nested);
                            nested.forEach(e -> error(errors, path + ".data." + e));
                            if (nested.isEmpty()) blocks.add(new ChatContentBlock("WORKOUT_PLAN", null, plan));
                        }
                    }
                }
                case "NUTRITION_PLAN" -> {
                    if (hasNutrition) {
                        error(errors, path + " duplicates NUTRITION_PLAN");
                    } else {
                        hasNutrition = true;
                        JsonNode dataNode = block.path("data");
                        if (!dataNode.isObject()) {
                            error(errors, path + ".data must be an object");
                        } else {
                            List<String> nested = new ArrayList<>();
                            NutritionPlanData plan = nutrition(dataNode, nested);
                            nested.forEach(e -> error(errors, path + ".data." + e));
                            if (nested.isEmpty()) blocks.add(new ChatContentBlock("NUTRITION_PLAN", null, plan));
                        }
                    }
                }
                default -> error(errors, path + ".type must be MESSAGE, WORKOUT_PLAN or NUTRITION_PLAN");
            }
            index++;
            if (errors.size() >= MAX_ERRORS) break;
        }
        if (blocks.isEmpty() && errors.isEmpty()) error(errors, "at least one valid component is required");
        return errors.isEmpty() ? new AutoChatData(List.copyOf(blocks)) : null;
    }

    // ---------------------------------------------------------------- WORKOUT_PLAN

    private static WorkoutPlanData workout(JsonNode root, List<String> errors) {
        String title = text(root, "title", 100, true, "", errors);
        String goal = text(root, "goal", 200, false, "", errors);
        List<String> notes = stringList(root, "notes", 10, 200, "", errors);

        List<WorkoutDayData> days = new ArrayList<>();
        JsonNode daysNode = root.path("days");
        if (!daysNode.isArray() || daysNode.size() < 1 || daysNode.size() > 7) {
            error(errors, "days must be a list of 1 to 7 training days");
        } else {
            int i = 0;
            for (JsonNode d : daysNode) {
                String p = "days[" + i + "]";
                if (!d.isObject()) {
                    error(errors, p + " must be an object");
                    i++;
                    continue;
                }
                String name = text(d, "name", 80, true, p, errors);
                String focus = text(d, "focus", 100, false, p, errors);
                Integer dayNumber = integer(d, "dayNumber", 0, 6, p, errors);
                List<WorkoutExerciseData> exercises = new ArrayList<>();
                JsonNode exNode = d.path("exercises");
                if (!exNode.isArray() || exNode.size() < 1 || exNode.size() > 12) {
                    error(errors, p + ".exercises must be a list of 1 to 12 exercises");
                } else {
                    int j = 0;
                    for (JsonNode e : exNode) {
                        String ep = p + ".exercises[" + j + "]";
                        if (!e.isObject()) {
                            error(errors, ep + " must be an object");
                            j++;
                            continue;
                        }
                        String exName = text(e, "name", 80, true, ep, errors);
                        Integer sets = integer(e, "sets", 1, 10, ep, errors);
                        String reps = reps(e, ep, errors);
                        Integer rest = integer(e, "restSeconds", 0, 600, ep, errors);
                        String exNotes = text(e, "notes", 200, false, ep, errors);
                        Integer targetReps = integer(e, "targetReps", 1, 100, ep, errors);
                        exercises.add(new WorkoutExerciseData(exName, sets, reps, rest, exNotes, targetReps));
                        j++;
                    }
                }
                days.add(new WorkoutDayData(name, focus, exercises, dayNumber));
                i++;
            }
        }
        return new WorkoutPlanData(title, goal, days, notes);
    }

    // ---------------------------------------------------------------- NUTRITION_PLAN

    private static NutritionPlanData nutrition(JsonNode root, List<String> errors) {
        String title = text(root, "title", 100, true, "", errors);
        Integer calories = integer(root, "caloriesKcal", 500, 8000, "", errors);
        Integer protein = integer(root, "proteinGrams", 0, 1000, "", errors);
        Integer carbs = integer(root, "carbsGrams", 0, 1500, "", errors);
        Integer fat = integer(root, "fatGrams", 0, 500, "", errors);
        List<String> notes = stringList(root, "notes", 10, 200, "", errors);

        // The three macros and the calorie target must roughly agree (4/4/9 kcal per gram).
        if (calories != null && protein != null && carbs != null && fat != null) {
            double fromMacros = protein * 4.0 + carbs * 4.0 + fat * 9.0;
            if (Math.abs(fromMacros - calories) > calories * 0.30) {
                error(errors, "caloriesKcal does not match proteinGrams, carbsGrams and fatGrams "
                        + "(4/4/9 kcal per gram)");
            }
        }

        List<NutritionMealData> meals = new ArrayList<>();
        JsonNode mealsNode = root.path("meals");
        if (!mealsNode.isArray() || mealsNode.size() < 1 || mealsNode.size() > 8) {
            error(errors, "meals must be a list of 1 to 8 meals");
        } else {
            int i = 0;
            for (JsonNode m : mealsNode) {
                String p = "meals[" + i + "]";
                if (!m.isObject()) {
                    error(errors, p + " must be an object");
                    i++;
                    continue;
                }
                String name = text(m, "name", 80, true, p, errors);
                Integer mealCalories = integer(m, "caloriesKcal", 0, 4000, p, errors);
                String mealNotes = text(m, "notes", 200, false, p, errors);
                List<FoodItemData> items = new ArrayList<>();
                JsonNode itemsNode = m.path("items");
                if (!itemsNode.isArray() || itemsNode.size() < 1 || itemsNode.size() > 12) {
                    error(errors, p + ".items must be a list of 1 to 12 foods");
                } else {
                    int j = 0;
                    for (JsonNode it : itemsNode) {
                        String ip = p + ".items[" + j + "]";
                        if (!it.isObject()) {
                            error(errors, ip + " must be an object");
                            j++;
                            continue;
                        }
                        String food = text(it, "food", 80, true, ip, errors);
                        Double quantity = decimal(it, "quantity", ip, errors);
                        String unit = text(it, "unit", 20, quantity != null, ip, errors);
                        Integer itemCalories = integer(it, "caloriesKcal", 0, 3000, ip, errors);
                        items.add(new FoodItemData(food, quantity, unit, itemCalories));
                        j++;
                    }
                }
                meals.add(new NutritionMealData(name, mealCalories, items, mealNotes));
                i++;
            }
        }
        return new NutritionPlanData(title, calories, protein, carbs, fat, meals, notes);
    }

    // ---------------------------------------------------------------- FOOD_ANALYSIS

    private static final int MAX_FOOD_ITEMS = 15;

    /**
     * The model's totals are ignored: totals are computed here from the validated items, so they can
     * never disagree with them. isEstimate is always true. Items with no number stay null.
     */
    private static FoodAnalysisData foodAnalysis(JsonNode root, List<String> errors) {
        String summary = text(root, "summary", 300, false, "", errors);
        List<String> assumptions = stringList(root, "assumptions", 10, 200, "", errors);
        List<String> uncertainties = stringList(root, "uncertainties", 10, 200, "", errors);

        String confidence = null;
        JsonNode c = root.path("confidence");
        if (c.isTextual()) {
            String v = c.asText().trim().toUpperCase(java.util.Locale.ROOT);
            if (v.equals("LOW") || v.equals("MEDIUM") || v.equals("HIGH")) confidence = v;
        }

        List<FoodAnalysisItemData> items = new ArrayList<>();
        JsonNode itemsNode = root.path("items");
        if (!itemsNode.isArray() || itemsNode.size() > MAX_FOOD_ITEMS) {
            error(errors, "items must be a list of 0 to " + MAX_FOOD_ITEMS + " foods");
        } else if (itemsNode.isEmpty()) {
            if (uncertainties.isEmpty()) {
                error(errors, "when no food is identified, uncertainties must explain that no food is visible");
            }
        } else {
            if (assumptions.isEmpty() && uncertainties.isEmpty()) {
                // A photo estimate that names no assumption at all is over-confident by construction.
                error(errors, "assumptions or uncertainties must name what cannot be seen "
                        + "(oil, sauces, hidden ingredients, real weight)");
            }
            int i = 0;
            for (JsonNode it : itemsNode) {
                String p = "items[" + i + "]";
                if (!it.isObject()) {
                    error(errors, p + " must be an object");
                    i++;
                    continue;
                }
                String name = text(it, "name", 80, true, p, errors);
                String portionDescription = text(it, "portionDescription", 100, false, p, errors);
                Double amount = decimal(it, "portionAmount", p, errors);
                String unit = text(it, "portionUnit", 20, amount != null, p, errors);
                Integer kcal = integer(it, "caloriesKcal", 0, 3000, p, errors);
                Double protein = decimalRange(it, "proteinG", 0, 300, p, errors);
                Double carbs = decimalRange(it, "carbsG", 0, 500, p, errors);
                Double fat = decimalRange(it, "fatG", 0, 300, p, errors);

                // Calories and macros of one item must roughly agree (4/4/9 kcal per gram).
                if (kcal != null && protein != null && carbs != null && fat != null) {
                    double fromMacros = protein * 4.0 + carbs * 4.0 + fat * 9.0;
                    if (Math.abs(fromMacros - kcal) > kcal * 0.40 + 40) {
                        error(errors, p + ".caloriesKcal does not match proteinG, carbsG and fatG "
                                + "(4/4/9 kcal per gram)");
                    }
                }
                items.add(new FoodAnalysisItemData(name, portionDescription, amount, unit, kcal, protein, carbs, fat));
                i++;
            }
        }

        FoodTotalsData totals = totals(items);
        if (totals.caloriesKcal() != null && totals.caloriesKcal() > 6000) {
            error(errors, "the total of caloriesKcal is not plausible for one meal photo");
        }
        return new FoodAnalysisData(summary, items, totals, assumptions, uncertainties, confidence, true);
    }

    private static FoodTotalsData totals(List<FoodAnalysisItemData> items) {
        Integer kcal = null;
        Double protein = null, carbs = null, fat = null;
        for (FoodAnalysisItemData it : items) {
            if (it.caloriesKcal() != null) kcal = (kcal == null ? 0 : kcal) + it.caloriesKcal();
            if (it.proteinG() != null) protein = (protein == null ? 0.0 : protein) + it.proteinG();
            if (it.carbsG() != null) carbs = (carbs == null ? 0.0 : carbs) + it.carbsG();
            if (it.fatG() != null) fat = (fat == null ? 0.0 : fat) + it.fatG();
        }
        return new FoodTotalsData(kcal, round1(protein), round1(carbs), round1(fat));
    }

    private static Double round1(Double v) {
        return v == null ? null : Math.round(v * 10.0) / 10.0;
    }

    /** Amount in [min, max] (0 allowed, unlike {@link #decimal}); rounded to one decimal. Missing / null -> null. */
    private static Double decimalRange(JsonNode node, String field, double min, double max,
                                       String parent, List<String> errors) {
        JsonNode n = node.path(field);
        String where = path(parent, field);
        if (n.isMissingNode() || n.isNull()) return null;
        double d;
        if (n.isNumber()) {
            d = n.asDouble();
        } else if (n.isTextual()) {
            try {
                d = Double.parseDouble(n.asText().trim());
            } catch (NumberFormatException e) {
                error(errors, where + " must be a number from " + min + " to " + max);
                return null;
            }
        } else {
            error(errors, where + " must be a number from " + min + " to " + max);
            return null;
        }
        if (Double.isNaN(d) || d < min || d > max) {
            error(errors, where + " must be a number from " + min + " to " + max);
            return null;
        }
        return Math.round(d * 10.0) / 10.0;
    }

    // ---------------------------------------------------------------- field checks

    private static void error(List<String> errors, String message) {
        if (errors.size() < MAX_ERRORS) errors.add(message);
    }

    private static String path(String parent, String field) {
        return parent.isEmpty() ? field : parent + "." + field;
    }

    /** Text field. Missing / null -> null (an error when required). */
    private static String text(JsonNode node, String field, int max, boolean required,
                               String parent, List<String> errors) {
        JsonNode n = node.path(field);
        String where = path(parent, field);
        if (n.isMissingNode() || n.isNull()) {
            if (required) error(errors, where + " is required");
            return null;
        }
        if (!n.isTextual()) {
            error(errors, where + " must be text");
            return null;
        }
        String v = n.asText().trim();
        if (v.isEmpty()) {
            if (required) error(errors, where + " must not be empty");
            return null;
        }
        if (v.length() > max) {
            error(errors, where + " is longer than " + max + " characters");
            return null;
        }
        return v;
    }

    /** Whole number in [min, max]. Missing / null -> null. A numeric string such as "3" is accepted. */
    private static Integer integer(JsonNode node, String field, int min, int max,
                                   String parent, List<String> errors) {
        JsonNode n = node.path(field);
        String where = path(parent, field);
        if (n.isMissingNode() || n.isNull()) return null;
        double d;
        if (n.isNumber()) {
            d = n.asDouble();
        } else if (n.isTextual()) {
            try {
                d = Double.parseDouble(n.asText().trim());
            } catch (NumberFormatException e) {
                error(errors, where + " must be a whole number from " + min + " to " + max);
                return null;
            }
        } else {
            error(errors, where + " must be a whole number from " + min + " to " + max);
            return null;
        }
        if (d != Math.rint(d) || d < min || d > max) {
            error(errors, where + " must be a whole number from " + min + " to " + max);
            return null;
        }
        return (int) d;
    }

    /** Positive amount (quantity of a food). Missing / null -> null. */
    private static Double decimal(JsonNode node, String field, String parent, List<String> errors) {
        JsonNode n = node.path(field);
        String where = path(parent, field);
        if (n.isMissingNode() || n.isNull()) return null;
        double d;
        if (n.isNumber()) {
            d = n.asDouble();
        } else if (n.isTextual()) {
            try {
                d = Double.parseDouble(n.asText().trim());
            } catch (NumberFormatException e) {
                error(errors, where + " must be a positive number");
                return null;
            }
        } else {
            error(errors, where + " must be a positive number");
            return null;
        }
        if (Double.isNaN(d) || d <= 0 || d > 10000) {
            error(errors, where + " must be a positive number up to 10000");
            return null;
        }
        return d;
    }

    /** reps may be a number (10) or text ("8-12"). */
    private static String reps(JsonNode node, String parent, List<String> errors) {
        JsonNode n = node.path("reps");
        String where = path(parent, "reps");
        if (n.isMissingNode() || n.isNull()) return null;
        if (n.isNumber()) {
            double d = n.asDouble();
            if (d != Math.rint(d) || d < 1 || d > 100) {
                error(errors, where + " must be from 1 to 100 or a range such as \"8-12\"");
                return null;
            }
            return String.valueOf((int) d);
        }
        if (n.isTextual()) {
            String v = n.asText().trim();
            if (v.isEmpty()) return null;
            if (v.length() > 20) {
                error(errors, where + " is longer than 20 characters");
                return null;
            }
            return v;
        }
        error(errors, where + " must be a number or text such as \"8-12\"");
        return null;
    }

    /** List of short texts. A single text is accepted as a list of one. */
    private static List<String> stringList(JsonNode node, String field, int maxItems, int maxLen,
                                           String parent, List<String> errors) {
        JsonNode n = node.path(field);
        String where = path(parent, field);
        List<String> out = new ArrayList<>();
        if (n.isMissingNode() || n.isNull()) return out;
        if (n.isTextual()) {
            String v = n.asText().trim();
            if (!v.isEmpty()) out.add(v.length() > maxLen ? v.substring(0, maxLen) : v);
            return out;
        }
        if (!n.isArray() || n.size() > maxItems) {
            error(errors, where + " must be a list of at most " + maxItems + " short texts");
            return out;
        }
        for (JsonNode x : n) {
            if (!x.isTextual()) {
                error(errors, where + " must contain only text");
                return out;
            }
            String v = x.asText().trim();
            if (v.isEmpty()) continue;
            out.add(v.length() > maxLen ? v.substring(0, maxLen) : v);
        }
        return out;
    }
}
