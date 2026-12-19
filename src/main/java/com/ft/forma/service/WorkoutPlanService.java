package com.ft.forma.service;

import com.ft.forma.dto.WorkoutDtos.*;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.dto.StructuredDtos.WorkoutDayData;
import com.ft.forma.dto.StructuredDtos.WorkoutExerciseData;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.enums.EquipmentEnum;
import com.ft.forma.entity.workout.WorkoutDay;
import com.ft.forma.entity.workout.WorkoutExercise;
import com.ft.forma.entity.workout.WorkoutPlan;
import com.ft.forma.entity.workout.WorkoutSet;
import com.ft.forma.logic.DayNamer;
import com.ft.forma.logic.ExerciseCatalog;
import com.ft.forma.logic.ExerciseCatalog.Ex;
import com.ft.forma.logic.ExerciseCatalog.Gear;
import com.ft.forma.logic.PlanGenerator.GDay;
import com.ft.forma.logic.PlanGenerator.GExercise;
import com.ft.forma.logic.PlanGenerator.GPlan;
import com.ft.forma.logic.PlanGenerator.GSet;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.workout.WorkoutDayRepository;
import com.ft.forma.repository.workout.WorkoutExerciseRepository;
import com.ft.forma.repository.workout.WorkoutPlanRepository;
import com.ft.forma.repository.workout.WorkoutSetRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * The user's weekly plan: plan > days > exercises > sets.
 *
 * Rules that matter (see BACKEND_API.md):
 *  - every {id} must belong to the caller (404 otherwise);
 *  - a weekday with no exercises has no row (empty days are deleted);
 *  - UNIQUE(day, exercise_order): orders are renumbered in two flushed phases;
 *  - days and exercises are read and written through repositories, never through
 *    the parents' collections, so a deleted row can never be re-saved by cascade.
 */
@Service
public class WorkoutPlanService {

    private static final int TEMP_ORDER_BASE = 1000;

    private final WorkoutPlanRepository planRepository;
    private final WorkoutDayRepository dayRepository;
    private final WorkoutExerciseRepository exerciseRepository;
    private final WorkoutSetRepository setRepository;
    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final IdempotencyService idempotency;

    public WorkoutPlanService(
            WorkoutPlanRepository planRepository,
            WorkoutDayRepository dayRepository,
            WorkoutExerciseRepository exerciseRepository,
            WorkoutSetRepository setRepository,
            ProfileRepository profileRepository,
            UserRepository userRepository,
            IdempotencyService idempotency
    ) {
        this.planRepository = planRepository;
        this.dayRepository = dayRepository;
        this.exerciseRepository = exerciseRepository;
        this.setRepository = setRepository;
        this.profileRepository = profileRepository;
        this.userRepository = userRepository;
        this.idempotency = idempotency;
    }

    // ---- read --------------------------------------------------------------

    @Transactional(readOnly = true)
    public PlanDto getPlan(UUID userId) {
        return toDto(planOf(userId));
    }

    /** Same as {@link #getPlan} but empty instead of 404 (used where a missing plan is normal). */
    @Transactional(readOnly = true)
    public Optional<PlanDto> findPlan(UUID userId) {
        return planRepository.findByUser_Id(userId).map(this::toDto);
    }

    // ---- onboarding --------------------------------------------------------

    /**
     * Replaces the user's plan with a generated one (onboarding may be repeated).
     *
     * The plan row is kept and its days, exercises and sets are removed with
     * three explicit bulk deletes in foreign-key order (sets, exercises, days).
     * This replaces "delete the plan and let JPA cascade through three levels
     * of lazy collections", the one step that only runs on a repeat, and it
     * cannot hit a unique-key clash because every old row is gone (flushed)
     * before the first new row is inserted.
     */
    @Transactional
    public PlanDto replaceWithGenerated(User user, GPlan generated) {
        final String description = "Generated for you at onboarding";
        WorkoutPlan plan = planRepository.findByUser_Id(user.getId()).orElse(null);
        if (plan == null) {
            plan = planRepository.save(new WorkoutPlan(user, generated.name(), description));
        } else {
            UUID planId = plan.getId();
            setRepository.deleteAllInPlan(planId);
            exerciseRepository.deleteAllInPlan(planId);
            dayRepository.deleteAllInPlan(planId);
            plan.rename(generated.name(), description);
            planRepository.saveAndFlush(plan);
        }

        for (GDay d : generated.days()) {
            WorkoutDay day = dayRepository.save(new WorkoutDay(plan, d.name(), d.dayNumber()));
            int order = 1;
            for (GExercise e : d.exercises()) {
                WorkoutExercise exercise = new WorkoutExercise(day, e.exerciseName(), order++);
                int setNumber = 1;
                for (GSet s : e.sets()) {
                    exercise.addSet(new WorkoutSet(setNumber++, s.reps(), decimal(s.weightKg())));
                }
                exerciseRepository.save(exercise);
            }
        }
        return toDto(plan);
    }

    // ---- edit --------------------------------------------------------------

    @Transactional
    public PlanExerciseDto addExercise(UUID userId, AddExerciseRequest req, String key) {
        User user = user(userId);
        return idempotency.once(user, key, "POST /workout/plan/exercises", PlanExerciseDto.class, () -> {
            WorkoutPlan plan = planOf(userId);
            WorkoutDay day = dayOrCreate(plan, req.day());

            List<WorkoutExercise> existing =
                    exerciseRepository.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(day.getId());
            int order = existing.isEmpty()
                    ? 1
                    : existing.get(existing.size() - 1).getExerciseOrder() + 1;

            WorkoutExercise exercise = new WorkoutExercise(day, canonicalName(req.exerciseName()), order);
            int setNumber = 1;
            for (SetInput s : req.sets()) {
                exercise.addSet(new WorkoutSet(setNumber++, s.reps(), decimal(s.weightKg())));
            }
            exercise = exerciseRepository.save(exercise);

            renameDay(day);
            return toDto(exercise);
        });
    }

    /** Replace the sets and/or move the exercise to another weekday. */
    @Transactional
    public void updateExercise(UUID userId, UUID exerciseId, UpdateExerciseRequest req, String key) {
        User user = user(userId);
        idempotency.once(user, key, "PUT /workout/plan/exercises/" + exerciseId, Void.class, () -> {
            WorkoutExercise exercise = owned(userId, exerciseId);
            WorkoutDay from = exercise.getWorkoutDay();

            if (req.sets() != null) {
                List<BigDecimal> weights = new ArrayList<>();
                List<Integer> reps = new ArrayList<>();
                for (SetInput s : req.sets()) {
                    weights.add(decimal(s.weightKg()));
                    reps.add(s.reps());
                }
                exercise.replaceSets(weights, reps);
            }

            if (req.day() != null && req.day() != from.getDayNumber()) {
                WorkoutDay to = dayOrCreate(from.getWorkoutPlan(), req.day());
                List<WorkoutExercise> target =
                        exerciseRepository.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(to.getId());
                int order = target.isEmpty()
                        ? 1
                        : target.get(target.size() - 1).getExerciseOrder() + 1;

                exercise.moveTo(to, order);
                exerciseRepository.flush();

                closeGapOrDelete(from);
                renameDay(to);
            } else {
                renameDay(from);
            }
            return null;
        });
    }

    @Transactional
    public void deleteExercise(UUID userId, UUID exerciseId, String key) {
        User user = user(userId);
        idempotency.once(user, key, "DELETE /workout/plan/exercises/" + exerciseId, Void.class, () -> {
            WorkoutExercise exercise = owned(userId, exerciseId);
            WorkoutDay day = exercise.getWorkoutDay();

            exerciseRepository.delete(exercise);
            exerciseRepository.flush();

            closeGapOrDelete(day);
            return null;
        });
    }

    @Transactional
    public void reorder(UUID userId, int dayNumber, List<String> entryIds, String key) {
        if (dayNumber < 0 || dayNumber > 6) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Day must be between 0 and 6.");
        }
        User user = user(userId);
        idempotency.once(user, key, "PUT /workout/plan/days/" + dayNumber + "/order", Void.class, () -> {
            WorkoutPlan plan = planOf(userId);
            WorkoutDay day = dayRepository.findByWorkoutPlan_IdAndDayNumber(plan.getId(), dayNumber)
                    .orElseThrow(() -> notFound("That day has no exercises."));

            List<WorkoutExercise> current =
                    exerciseRepository.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(day.getId());
            Map<UUID, WorkoutExercise> byId = new LinkedHashMap<>();
            for (WorkoutExercise e : current) byId.put(e.getId(), e);

            List<WorkoutExercise> ordered = new ArrayList<>();
            Set<UUID> placed = new HashSet<>();
            for (String raw : entryIds) {
                UUID id = parseId(raw);
                WorkoutExercise e = byId.get(id);
                if (e == null) throw notFound("Exercise not found.");
                if (placed.add(id)) ordered.add(e);
            }
            // Anything the client did not list keeps its place after the listed ones.
            for (WorkoutExercise e : current) {
                if (placed.add(e.getId())) ordered.add(e);
            }

            renumber(ordered);
            return null;
        });
    }

    /**
     * Appends a validated Shafeq proposal to the caller's existing plan.
     * Existing days and exercises are preserved; proposed exercises are appended to their
     * corresponding backend-numbered weekdays. The caller (WorkoutActionService) owns the
     * surrounding transaction so action-state changes and workout writes commit atomically.
     */
    @Transactional
    public PlanDto appendAiProposal(UUID userId, WorkoutPlanData proposal) {
        WorkoutPlan plan = planOf(userId);

        for (WorkoutDayData proposedDay : proposal.days()) {
            // The action service revalidates persisted JSON immediately before calling this method.
            int dayNumber = proposedDay.dayNumber();
            WorkoutDay day = dayOrCreate(plan, dayNumber);
            List<WorkoutExercise> existing =
                    exerciseRepository.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(day.getId());
            int order = existing.isEmpty()
                    ? 1
                    : existing.get(existing.size() - 1).getExerciseOrder() + 1;

            for (WorkoutExerciseData proposedExercise : proposedDay.exercises()) {
                WorkoutExercise exercise = new WorkoutExercise(
                        day, canonicalName(proposedExercise.name()), order++);
                int setNumber = 1;
                for (int i = 0; i < proposedExercise.sets(); i++) {
                    // The workout domain stores reps and weight per set. The AI only supplies
                    // a target rep count, so repeat that target and use 0 kg (unknown weight).
                    exercise.addSet(new WorkoutSet(
                            setNumber++, proposedExercise.targetReps(), BigDecimal.ZERO.setScale(2)));
                }
                exerciseRepository.save(exercise);
            }
            renameDay(day);
        }

        return toDto(plan);
    }

    // ---- alternatives ------------------------------------------------------

    /** Swap suggestions. The app falls back to its own list when this is empty. */
    @Transactional(readOnly = true)
    public List<AlternativeDto> alternatives(UUID userId, String exerciseName, String reason) {
        Optional<Ex> original = ExerciseCatalog.byName(exerciseName);
        if (original.isEmpty()) return List.of();
        Ex orig = original.get();

        EquipmentEnum equipment = profileRepository.findByUser_Id(userId)
                .map(Profile::getEquipment)
                .orElse(EquipmentEnum.FULL_GYM);

        String r = reason == null ? "" : reason.toLowerCase(Locale.ROOT);

        record Scored(Ex ex, int score) {}
        List<Scored> scored = new ArrayList<>();

        for (Ex e : ExerciseCatalog.ALL) {
            if (e.name().equals(orig.name())) continue;
            if (!ExerciseCatalog.available(e, equipment)) continue;
            if (r.contains("no " + e.gear().name().toLowerCase(Locale.ROOT))) continue; // "No barbell"

            int score;
            if (e.muscle() == orig.muscle()) score = 88;
            else if (e.muscle().pattern() == orig.muscle().pattern()) score = 70;
            else continue;

            if (e.compound() == orig.compound()) score += 4;
            if (r.contains("taken") || r.contains("busy")) {
                score += e.gear() == orig.gear() ? -6 : 2; // prefer a different station
            }
            if (r.contains("injur") && (e.gear() == Gear.MACHINE || e.gear() == Gear.CABLE)) {
                score += 4; // guided movements are gentler
            }
            scored.add(new Scored(e, Math.min(score, 99)));
        }

        scored.sort(Comparator
                .comparingInt(Scored::score).reversed()
                .thenComparing(s -> s.ex().name()));

        List<AlternativeDto> out = new ArrayList<>();
        for (Scored s : scored) {
            if (out.size() == 6) break;
            String note = s.ex().muscle() == orig.muscle()
                    ? "Same muscle. Try " + (s.ex().compound() ? "4 x 8." : "3 x 12.")
                    : "Similar movement pattern. Try " + (s.ex().compound() ? "4 x 8." : "3 x 12.");
            out.add(new AlternativeDto(s.ex().name(), note, s.score()));
        }
        return out;
    }

    // ---- helpers -----------------------------------------------------------

    private WorkoutPlan planOf(UUID userId) {
        return planRepository.findByUser_Id(userId)
                .orElseThrow(() -> notFound("No workout plan yet. Finish onboarding first."));
    }

    private WorkoutExercise owned(UUID userId, UUID exerciseId) {
        return exerciseRepository.findByIdAndWorkoutDay_WorkoutPlan_User_Id(exerciseId, userId)
                .orElseThrow(() -> notFound("Exercise not found."));
    }

    private User user(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in again."));
    }

    private WorkoutDay dayOrCreate(WorkoutPlan plan, int dayNumber) {
        return dayRepository.findByWorkoutPlan_IdAndDayNumber(plan.getId(), dayNumber)
                .orElseGet(() -> dayRepository.save(new WorkoutDay(plan, "Workout", dayNumber)));
    }

    /** After an exercise left a day: delete the day if empty, otherwise close the order gap. */
    private void closeGapOrDelete(WorkoutDay day) {
        List<WorkoutExercise> left =
                exerciseRepository.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(day.getId());
        if (left.isEmpty()) {
            dayRepository.delete(day);
        } else {
            renumber(left);
            renameDay(day);
        }
    }

    /**
     * Gives the exercises the orders 1..n in the given sequence. UNIQUE(day, order)
     * forbids two rows holding the same order, so first park every row on a
     * temporary order, flush, then write the final one.
     */
    private void renumber(List<WorkoutExercise> ordered) {
        boolean alreadyRight = true;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getExerciseOrder() != i + 1) {
                alreadyRight = false;
                break;
            }
        }
        if (alreadyRight) return;

        for (int i = 0; i < ordered.size(); i++) {
            ordered.get(i).setExerciseOrder(TEMP_ORDER_BASE + i);
        }
        exerciseRepository.flush();

        for (int i = 0; i < ordered.size(); i++) {
            ordered.get(i).setExerciseOrder(i + 1);
        }
        exerciseRepository.flush();
    }

    /** Keeps the stored day name in step with what the day contains. */
    private void renameDay(WorkoutDay day) {
        List<WorkoutExercise> exercises =
                exerciseRepository.findAllByWorkoutDay_IdOrderByExerciseOrderAsc(day.getId());
        List<String> names = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (WorkoutExercise e : exercises) {
            names.add(e.getExerciseName());
            counts.add(e.getSets().size());
        }
        day.setName(DayNamer.title(names, counts));
    }

    private static String canonicalName(String raw) {
        return ExerciseCatalog.byName(raw).map(Ex::name).orElse(raw.trim());
    }

    private static BigDecimal decimal(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static UUID parseId(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid exercise id.");
        }
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    // ---- mapping -----------------------------------------------------------

    private PlanExerciseDto toDto(WorkoutExercise e) {
        List<PlanSetDto> sets = new ArrayList<>();
        for (WorkoutSet s : e.getSets()) {
            sets.add(new PlanSetDto(s.getSetNumber(), s.getReps(), s.getWeightKg().doubleValue()));
        }
        return new PlanExerciseDto(e.getId().toString(), e.getExerciseName(), e.getExerciseOrder(), sets);
    }

    /** Three queries for the whole plan, grouped in memory. */
    private PlanDto toDto(WorkoutPlan plan) {
        UUID planId = plan.getId();

        Map<UUID, List<PlanSetDto>> setsByExercise = new HashMap<>();
        for (Object[] row : setRepository.findAllInPlan(planId)) {
            UUID exerciseId = (UUID) row[0];
            WorkoutSet s = (WorkoutSet) row[1];
            setsByExercise.computeIfAbsent(exerciseId, k -> new ArrayList<>())
                    .add(new PlanSetDto(s.getSetNumber(), s.getReps(), s.getWeightKg().doubleValue()));
        }

        Map<UUID, List<PlanExerciseDto>> exercisesByDay = new HashMap<>();
        for (WorkoutExercise e : exerciseRepository.findAllInPlan(planId)) {
            exercisesByDay.computeIfAbsent(e.getWorkoutDay().getId(), k -> new ArrayList<>())
                    .add(new PlanExerciseDto(
                            e.getId().toString(),
                            e.getExerciseName(),
                            e.getExerciseOrder(),
                            setsByExercise.getOrDefault(e.getId(), List.of())
                    ));
        }

        List<PlanDayDto> days = new ArrayList<>();
        for (WorkoutDay d : dayRepository.findAllByWorkoutPlan_IdOrderByDayNumberAsc(planId)) {
            days.add(new PlanDayDto(
                    d.getDayNumber(),
                    d.getName(),
                    exercisesByDay.getOrDefault(d.getId(), List.of())
            ));
        }
        return new PlanDto(plan.getName(), days);
    }
}
