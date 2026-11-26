package com.ft.forma.logic;

import com.ft.forma.entity.identity.enums.EquipmentEnum;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** The exercise library the app ships (names are the contract, see BACKEND_API.md). */
public final class ExerciseCatalog {

    private ExerciseCatalog() {}

    public enum Muscle {
        CHEST, BACK, SHOULDERS, BICEPS, TRICEPS, QUADS, HAMSTRINGS, GLUTES, CALVES, CORE;

        public Pattern pattern() {
            return switch (this) {
                case CHEST, SHOULDERS, TRICEPS -> Pattern.PUSH;
                case BACK, BICEPS -> Pattern.PULL;
                case QUADS, HAMSTRINGS, GLUTES, CALVES -> Pattern.LEGS;
                case CORE -> Pattern.CORE;
            };
        }
    }

    public enum Pattern { PUSH, PULL, LEGS, CORE }

    public enum Gear { BARBELL, DUMBBELL, MACHINE, CABLE, BODYWEIGHT }

    public record Ex(String name, Muscle muscle, Gear gear, boolean compound) {}

    /** Same order as the app: compound lifts come first inside each muscle. */
    public static final List<Ex> ALL = List.of(
            new Ex("Barbell Bench Press", Muscle.CHEST, Gear.BARBELL, true),
            new Ex("Incline Dumbbell Press", Muscle.CHEST, Gear.DUMBBELL, true),
            new Ex("Dumbbell Bench Press", Muscle.CHEST, Gear.DUMBBELL, true),
            new Ex("Machine Chest Press", Muscle.CHEST, Gear.MACHINE, false),
            new Ex("Cable Fly", Muscle.CHEST, Gear.CABLE, false),
            new Ex("Push-ups", Muscle.CHEST, Gear.BODYWEIGHT, true),

            new Ex("Pull-ups", Muscle.BACK, Gear.BODYWEIGHT, true),
            new Ex("Barbell Row", Muscle.BACK, Gear.BARBELL, true),
            new Ex("Lat Pulldown", Muscle.BACK, Gear.CABLE, true),
            new Ex("Seated Cable Row", Muscle.BACK, Gear.CABLE, false),
            new Ex("One-arm Dumbbell Row", Muscle.BACK, Gear.DUMBBELL, true),

            new Ex("Overhead Press", Muscle.SHOULDERS, Gear.BARBELL, true),
            new Ex("Dumbbell Shoulder Press", Muscle.SHOULDERS, Gear.DUMBBELL, true),
            new Ex("Lateral Raise", Muscle.SHOULDERS, Gear.DUMBBELL, false),
            new Ex("Face Pull", Muscle.SHOULDERS, Gear.CABLE, false),

            new Ex("Barbell Curl", Muscle.BICEPS, Gear.BARBELL, false),
            new Ex("Hammer Curl", Muscle.BICEPS, Gear.DUMBBELL, false),
            new Ex("Triceps Pushdown", Muscle.TRICEPS, Gear.CABLE, false),
            new Ex("Skull Crusher", Muscle.TRICEPS, Gear.BARBELL, false),
            new Ex("Dips", Muscle.TRICEPS, Gear.BODYWEIGHT, true),

            new Ex("Barbell Squat", Muscle.QUADS, Gear.BARBELL, true),
            new Ex("Leg Press", Muscle.QUADS, Gear.MACHINE, true),
            new Ex("Goblet Squat", Muscle.QUADS, Gear.DUMBBELL, true),
            new Ex("Walking Lunge", Muscle.QUADS, Gear.DUMBBELL, true),
            new Ex("Leg Extension", Muscle.QUADS, Gear.MACHINE, false),
            new Ex("Romanian Deadlift", Muscle.HAMSTRINGS, Gear.BARBELL, true),
            new Ex("Leg Curl", Muscle.HAMSTRINGS, Gear.MACHINE, false),
            new Ex("Hip Thrust", Muscle.GLUTES, Gear.BARBELL, true),
            new Ex("Glute Bridge", Muscle.GLUTES, Gear.BODYWEIGHT, false),
            new Ex("Standing Calf Raise", Muscle.CALVES, Gear.MACHINE, false),

            new Ex("Plank", Muscle.CORE, Gear.BODYWEIGHT, false),
            new Ex("Cable Crunch", Muscle.CORE, Gear.CABLE, false),
            new Ex("Hanging Leg Raise", Muscle.CORE, Gear.BODYWEIGHT, false)
    );

    /** Lunges are done without weights by body-weight users. */
    private static final Set<String> BODYWEIGHT_OK = Set.of("walking lunge");

    public static Optional<Ex> byName(String name) {
        if (name == null) return Optional.empty();
        String n = name.trim().toLowerCase(Locale.ROOT);
        return ALL.stream().filter(e -> e.name().toLowerCase(Locale.ROOT).equals(n)).findFirst();
    }

    public static boolean available(Ex e, EquipmentEnum equipment) {
        return switch (equipment) {
            case FULL_GYM -> true;
            case DUMBBELLS -> e.gear() == Gear.DUMBBELL || e.gear() == Gear.BODYWEIGHT;
            case BODY_WEIGHT -> e.gear() == Gear.BODYWEIGHT
                    || BODYWEIGHT_OK.contains(e.name().toLowerCase(Locale.ROOT));
        };
    }
}
