package com.ft.forma.logic;

import com.ft.forma.dto.CoachData;
import com.ft.forma.dto.StructuredDtos.*;

/**
 * Plain-text version of a structured answer. It is the "reply" field (so an app version that
 * does not know the structured contract still shows something readable) and the text stored as
 * the message content that later turns of the conversation see. No markdown.
 */
public final class StructuredTextRenderer {

    private StructuredTextRenderer() {}

    public static String render(CoachData data) {
        if (data instanceof WorkoutPlanData w) return workout(w);
        if (data instanceof ActionableWorkoutPlanData w) return workout(w.planData());
        if (data instanceof NutritionPlanData n) return nutrition(n);
        if (data instanceof FoodAnalysisData f) return food(f);
        if (data instanceof AutoChatData a) {
            StringBuilder out = new StringBuilder();
            for (ChatContentBlock block : a.blocks()) {
                String part = block.type().equals("MESSAGE") ? block.text() : render(block.data());
                if (part == null || part.isBlank()) continue;
                if (out.length() > 0) out.append("\n\n");
                out.append(part);
            }
            return out.toString();
        }
        return "";
    }

    private static String workout(WorkoutPlanData w) {
        StringBuilder sb = new StringBuilder(w.title());
        if (w.goal() != null) sb.append("\nGoal: ").append(w.goal());
        for (WorkoutDayData d : w.days()) {
            sb.append("\n\n").append(d.name());
            if (d.focus() != null) sb.append(" (").append(d.focus()).append(")");
            for (WorkoutExerciseData e : d.exercises()) {
                sb.append("\n- ").append(e.name());
                StringBuilder detail = new StringBuilder();
                if (e.sets() != null && e.reps() != null) detail.append(e.sets()).append(" x ").append(e.reps());
                else if (e.sets() != null) detail.append(e.sets()).append(" sets");
                else if (e.reps() != null) detail.append(e.reps()).append(" reps");
                if (e.restSeconds() != null) {
                    if (detail.length() > 0) detail.append(", ");
                    detail.append("rest ").append(e.restSeconds()).append(" s");
                }
                if (detail.length() > 0) sb.append(": ").append(detail);
                if (e.notes() != null) sb.append(" (").append(e.notes()).append(")");
            }
        }
        appendNotes(sb, w.notes());
        return sb.toString();
    }

    private static String nutrition(NutritionPlanData n) {
        StringBuilder sb = new StringBuilder(n.title());
        StringBuilder targets = new StringBuilder();
        if (n.caloriesKcal() != null) targets.append(n.caloriesKcal()).append(" kcal");
        if (n.proteinGrams() != null) joinTarget(targets, "protein " + n.proteinGrams() + " g");
        if (n.carbsGrams() != null) joinTarget(targets, "carbs " + n.carbsGrams() + " g");
        if (n.fatGrams() != null) joinTarget(targets, "fat " + n.fatGrams() + " g");
        if (targets.length() > 0) sb.append("\nDaily target: ").append(targets);
        for (NutritionMealData m : n.meals()) {
            sb.append("\n\n").append(m.name());
            if (m.caloriesKcal() != null) sb.append(" (").append(m.caloriesKcal()).append(" kcal)");
            for (FoodItemData f : m.items()) {
                sb.append("\n- ").append(f.food());
                if (f.quantity() != null && f.unit() != null) {
                    sb.append(": ").append(number(f.quantity())).append(' ').append(f.unit());
                }
                if (f.caloriesKcal() != null) sb.append(" (").append(f.caloriesKcal()).append(" kcal)");
            }
            if (m.notes() != null) sb.append("\n  ").append(m.notes());
        }
        appendNotes(sb, n.notes());
        return sb.toString();
    }

    private static String food(FoodAnalysisData f) {
        if (f.items() == null || f.items().isEmpty()) {
            StringBuilder noFood = new StringBuilder("I couldn't identify any food in this photo, so no nutrition values were estimated.");
            if (f.summary() != null && !f.summary().isBlank()) noFood.append('\n').append(f.summary());
            appendSection(noFood, "Could not tell from the photo", f.uncertainties());
            return noFood.toString();
        }
        StringBuilder sb = new StringBuilder("Estimate from your photo - not a measurement.");
        if (f.summary() != null) sb.append('\n').append(f.summary());
        for (FoodAnalysisItemData it : f.items()) {
            sb.append("\n- ").append(it.name());
            if (it.portionAmount() != null && it.portionUnit() != null) {
                sb.append(": about ").append(number(it.portionAmount())).append(' ').append(it.portionUnit());
            } else if (it.portionDescription() != null) {
                sb.append(": ").append(it.portionDescription());
            }
            if (it.caloriesKcal() != null) sb.append(" (about ").append(it.caloriesKcal()).append(" kcal)");
        }
        FoodTotalsData t = f.totals();
        StringBuilder total = new StringBuilder();
        if (t != null) {
            if (t.caloriesKcal() != null) total.append("about ").append(t.caloriesKcal()).append(" kcal");
            if (t.proteinG() != null) joinTarget(total, "protein " + number(t.proteinG()) + " g");
            if (t.carbsG() != null) joinTarget(total, "carbs " + number(t.carbsG()) + " g");
            if (t.fatG() != null) joinTarget(total, "fat " + number(t.fatG()) + " g");
        }
        if (total.length() > 0) sb.append("\n\nTotal: ").append(total);
        appendSection(sb, "Assumptions", f.assumptions());
        appendSection(sb, "Could not tell from the photo", f.uncertainties());
        sb.append("\n\nPlease check the portions and correct them before you save anything.");
        return sb.toString();
    }

    private static void appendSection(StringBuilder sb, String title, java.util.List<String> lines) {
        if (lines == null || lines.isEmpty()) return;
        sb.append("\n\n").append(title).append(':');
        for (String l : lines) sb.append("\n- ").append(l);
    }

    private static void joinTarget(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append(", ");
        sb.append(part);
    }

    private static void appendNotes(StringBuilder sb, java.util.List<String> notes) {
        if (notes == null || notes.isEmpty()) return;
        sb.append("\n\nNotes:");
        for (String note : notes) sb.append("\n- ").append(note);
    }

    private static String number(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
