package com.ft.forma.logic;

import com.ft.forma.logic.ExerciseCatalog.Pattern;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Names a day from its content. Same rules as the app ("Push Day", "Leg Day"...). */
public final class DayNamer {

    private DayNamer() {}

    public static String title(List<String> exerciseNames, List<Integer> setCounts) {
        Map<Pattern, Integer> p = new EnumMap<>(Pattern.class);
        int total = 0;
        for (int i = 0; i < exerciseNames.size(); i++) {
            Pattern pat = ExerciseCatalog.byName(exerciseNames.get(i))
                    .map(e -> e.muscle().pattern())
                    .orElse(Pattern.CORE);
            int sets = Math.max(1, setCounts.get(i));
            p.merge(pat, sets, Integer::sum);
            total += sets;
        }
        if (total == 0) return "Workout";
        if (share(p, Pattern.LEGS, total) >= 0.6) return "Leg Day";
        if (share(p, Pattern.PUSH, total) >= 0.6) return "Push Day";
        if (share(p, Pattern.PULL, total) >= 0.6) return "Pull Day";
        int legs = p.getOrDefault(Pattern.LEGS, 0);
        int upper = p.getOrDefault(Pattern.PUSH, 0) + p.getOrDefault(Pattern.PULL, 0);
        if (legs == 0 && upper > 0) return "Upper Body";
        if (legs > 0 && upper > 0) return "Full Body";
        return "Workout";
    }

    private static double share(Map<Pattern, Integer> p, Pattern k, int total) {
        return p.getOrDefault(k, 0) / (double) total;
    }
}
