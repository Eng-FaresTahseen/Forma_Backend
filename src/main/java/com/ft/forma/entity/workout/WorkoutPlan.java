package com.ft.forma.entity.workout;

import com.ft.forma.entity.identity.User;

import jakarta.persistence.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "workout_plans")
public class WorkoutPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(nullable = false)
    private String name;

    private String description;

    /**
     * Inverse side only. Services read and write days through the repositories,
     * never through this collection, so a deleted day can never be re-saved by cascade.
     */
    @OneToMany(
            mappedBy = "workoutPlan",
            cascade = CascadeType.ALL,
            orphanRemoval = true
    )
    @OrderBy("dayNumber ASC")
    private List<WorkoutDay> workoutDays = new ArrayList<>();

    protected WorkoutPlan() {}

    public WorkoutPlan(User user, String name, String description) {
        this.user = user;
        this.name = name;
        this.description = description;
    }

    /** Renames the plan in place (a recalculation keeps the same plan row). */
    public void rename(String name, String description) {
        this.name = name;
        this.description = description;
    }

    public void addWorkoutDay(WorkoutDay day) {
        workoutDays.add(day);
        day.setWorkoutPlan(this);
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public List<WorkoutDay> getWorkoutDays() {
        return workoutDays;
    }
}
