package com.ft.forma.logic;

import com.ft.forma.entity.identity.enums.EquipmentEnum;
import com.ft.forma.entity.identity.enums.ExperienceEnum;
import com.ft.forma.entity.identity.enums.GoalEnum;
import com.ft.forma.logic.ExerciseCatalog.Ex;
import com.ft.forma.logic.ExerciseCatalog.Gear;
import com.ft.forma.logic.ExerciseCatalog.Muscle;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Builds the first workout plan at onboarding. Pure logic, no database. */
public final class PlanGenerator {

    private PlanGenerator() {}

    public record GSet(int reps, double weightKg) {}

    public record GExercise(String exerciseName, List<GSet> sets) {}

    /** dayNumber uses the API numbering (0 = Saturday ... 6 = Friday). */
    public record GDay(int dayNumber, String name, List<GExercise> exercises) {}

    public record GPlan(String name, List<GDay> days) {}

    private enum Template { FULL_A, FULL_B, PUSH, PULL, LEGS, UPPER, LOWER }

    private record Slot(Muscle muscle, boolean compound, String prefer) {
        static Slot c(Muscle m) { return new Slot(m, true, null); }
        static Slot i(Muscle m) { return new Slot(m, false, null); }
        static Slot i(Muscle m, String prefer) { return new Slot(m, false, prefer); }
    }

    private static final Map<Template, List<Slot>> SLOTS = new EnumMap<>(Template.class);

    static {
        SLOTS.put(Template.FULL_A, List.of(
                Slot.c(Muscle.CHEST), Slot.c(Muscle.BACK), Slot.c(Muscle.QUADS),
                Slot.c(Muscle.HAMSTRINGS), Slot.i(Muscle.SHOULDERS), Slot.i(Muscle.CORE)));
        SLOTS.put(Template.FULL_B, List.of(
                Slot.c(Muscle.SHOULDERS), Slot.c(Muscle.BACK), Slot.c(Muscle.QUADS),
                Slot.c(Muscle.GLUTES), Slot.i(Muscle.TRICEPS), Slot.i(Muscle.BICEPS)));
        SLOTS.put(Template.PUSH, List.of(
                Slot.c(Muscle.CHEST), Slot.c(Muscle.CHEST), Slot.c(Muscle.SHOULDERS),
                Slot.i(Muscle.SHOULDERS, "Lateral Raise"), Slot.i(Muscle.TRICEPS), Slot.i(Muscle.TRICEPS)));
        SLOTS.put(Template.PULL, List.of(
                Slot.c(Muscle.BACK), Slot.c(Muscle.BACK), Slot.i(Muscle.BACK),
                Slot.i(Muscle.SHOULDERS, "Face Pull"), Slot.i(Muscle.BICEPS), Slot.i(Muscle.BICEPS)));
        SLOTS.put(Template.LEGS, List.of(
                Slot.c(Muscle.QUADS), Slot.c(Muscle.HAMSTRINGS), Slot.c(Muscle.GLUTES),
                Slot.i(Muscle.QUADS), Slot.i(Muscle.HAMSTRINGS), Slot.i(Muscle.CALVES)));
        SLOTS.put(Template.UPPER, List.of(
                Slot.c(Muscle.CHEST), Slot.c(Muscle.BACK), Slot.c(Muscle.SHOULDERS),
                Slot.i(Muscle.BACK), Slot.i(Muscle.BICEPS), Slot.i(Muscle.TRICEPS)));
        SLOTS.put(Template.LOWER, SLOTS.get(Template.LEGS));
    }

    /** Weekdays (ISO, 1 = Monday) used for each "days per week" choice. */
    private static final int[][] WEEKDAYS = {
            {},
            {1},
            {1, 4},
            {1, 3, 5},
            {1, 2, 4, 5},
            {1, 2, 3, 5, 6},
            {1, 2, 3, 4, 5, 6},
            {1, 2, 3, 4, 5, 6, 7}
    };

    public static GPlan generate(
            GoalEnum goal,
            ExperienceEnum experience,
            EquipmentEnum equipment,
            int daysPerWeek
    ) {
        int days = Math.max(1, Math.min(7, daysPerWeek));
        boolean beginner = experience == ExperienceEnum.BEGINNER;

        List<Template> split;
        String name;
        if (equipment == EquipmentEnum.BODY_WEIGHT && days >= 3 && days != 4) {
            // The body-weight library has a single pulling exercise, so a push/pull/legs
            // split would leave one-exercise days. Alternate two full-body days instead.
            split = new ArrayList<>();
            for (int i = 0; i < days; i++) {
                split.add(i % 2 == 0 ? Template.FULL_A : Template.FULL_B);
            }
            name = "Full Body";
        } else switch (days) {
            case 1 -> { split = List.of(Template.FULL_A); name = "Full Body"; }
            case 2 -> { split = List.of(Template.FULL_A, Template.FULL_B); name = "Full Body"; }
            case 3 -> {
                if (beginner) {
                    split = List.of(Template.FULL_A, Template.FULL_B, Template.FULL_A);
                    name = "Full Body";
                } else {
                    split = List.of(Template.PUSH, Template.PULL, Template.LEGS);
                    name = "Push / Pull / Legs";
                }
            }
            case 4 -> {
                split = List.of(Template.UPPER, Template.LOWER, Template.UPPER, Template.LOWER);
                name = "Upper / Lower";
            }
            case 5 -> {
                split = List.of(Template.PUSH, Template.PULL, Template.LEGS, Template.UPPER, Template.LOWER);
                name = "Push / Pull / Legs + Upper / Lower";
            }
            case 6 -> {
                split = List.of(Template.PUSH, Template.PULL, Template.LEGS,
                        Template.PUSH, Template.PULL, Template.LEGS);
                name = "Push / Pull / Legs";
            }
            default -> {
                split = List.of(Template.PUSH, Template.PULL, Template.LEGS,
                        Template.PUSH, Template.PULL, Template.LEGS, Template.FULL_B);
                name = "Push / Pull / Legs";
            }
        }

        Map<Template, Integer> seen = new EnumMap<>(Template.class);
        List<GDay> out = new ArrayList<>();
        int[] weekdays = WEEKDAYS[days];

        for (int i = 0; i < split.size(); i++) {
            Template t = split.get(i);
            int occurrence = seen.merge(t, 1, Integer::sum) - 1;
            List<GExercise> exercises = buildDay(t, occurrence, goal, experience, equipment);

            List<String> names = exercises.stream().map(GExercise::exerciseName).toList();
            List<Integer> counts = exercises.stream().map(e -> e.sets().size()).toList();
            out.add(new GDay(DayCodec.toServer(weekdays[i]), DayNamer.title(names, counts), exercises));
        }
        return new GPlan(name, out);
    }

    private static List<GExercise> buildDay(
            Template t, int occurrence, GoalEnum goal, ExperienceEnum exp, EquipmentEnum equipment
    ) {
        Set<String> used = new HashSet<>();
        List<GExercise> result = new ArrayList<>();
        for (Slot slot : SLOTS.get(t)) {
            Ex ex = pick(slot, used, occurrence, equipment);
            if (ex == null) continue;
            used.add(ex.name());
            result.add(new GExercise(ex.name(), sets(ex, goal, exp)));
        }
        return result;
    }

    private static Ex pick(Slot slot, Set<String> used, int occurrence, EquipmentEnum equipment) {
        if (slot.prefer() != null) {
            for (Ex e : ExerciseCatalog.ALL) {
                if (e.name().equals(slot.prefer()) && ExerciseCatalog.available(e, equipment)
                        && !used.contains(e.name())) {
                    return e;
                }
            }
        }
        List<Ex> candidates = candidates(slot, used, equipment, true);
        if (candidates.isEmpty()) candidates = candidates(slot, used, equipment, false);
        if (candidates.isEmpty()) return null;
        return candidates.get(occurrence % candidates.size());
    }

    private static List<Ex> candidates(Slot slot, Set<String> used, EquipmentEnum equipment, boolean strict) {
        List<Ex> list = new ArrayList<>();
        for (Ex e : ExerciseCatalog.ALL) {
            if (e.muscle() != slot.muscle()) continue;
            if (used.contains(e.name())) continue;
            if (!ExerciseCatalog.available(e, equipment)) continue;
            if (strict && e.compound() != slot.compound()) continue;
            list.add(e);
        }
        return list;
    }

    private static List<GSet> sets(Ex ex, GoalEnum goal, ExperienceEnum exp) {
        int count;
        if (ex.compound()) {
            count = exp == ExperienceEnum.BEGINNER ? 3 : 4;
        } else {
            count = exp == ExperienceEnum.BEGINNER ? 2 : 3;
        }

        int reps;
        if (ex.muscle() == Muscle.CALVES || ex.muscle() == Muscle.CORE) {
            reps = 15;
        } else if (ex.gear() == Gear.BODYWEIGHT) {
            reps = 12;
        } else if (ex.compound()) {
            reps = switch (goal) {
                case BUILD_MUSCLE -> 8;
                case LOSE_FAT, STAY_ACTIVE -> 10;
                case GET_STRONGER -> 5;
            };
        } else {
            reps = switch (goal) {
                case BUILD_MUSCLE, STAY_ACTIVE -> 12;
                case LOSE_FAT -> 15;
                case GET_STRONGER -> 8;
            };
        }

        List<GSet> sets = new ArrayList<>();
        for (int i = 0; i < count; i++) sets.add(new GSet(reps, 0));
        return sets;
    }
}
