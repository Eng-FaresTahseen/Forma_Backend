package com.ft.forma.entity.identity;

import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.entity.workout.WorkoutLog;
import com.ft.forma.entity.workout.WorkoutPlan;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {
    @GeneratedValue(strategy = GenerationType.UUID)
    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 8)
    private String publicId;

    @Column(nullable = false)
    private String name;

    private String passwordHash;

    @Column(nullable = false , unique = true)
    private String email;

    @OneToOne(mappedBy = "user")
    private Profile profile;

    @Column(updatable = false, nullable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "user")
    private List<NutritionLog> nutritionLogs = new ArrayList<>();

    @OneToOne(mappedBy = "user")
    private NutritionGoal nutrition;

    @OneToOne(mappedBy = "user")
    private WorkoutPlan workOutPlan;

    @OneToMany(mappedBy = "user")
    private List<WorkoutLog> workoutLogs =  new ArrayList<>();

    public User() {}

    public User(String publicId, String name, String passwordHash, String email) {
        this.publicId = publicId;
        this.name = name;
        this.passwordHash = passwordHash;
        this.email = email;
    }

    public UUID getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }
}
