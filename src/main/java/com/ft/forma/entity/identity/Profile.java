package com.ft.forma.entity.identity;

import com.ft.forma.entity.identity.enums.EquipmentEnum;
import com.ft.forma.entity.identity.enums.ExperienceEnum;
import com.ft.forma.entity.identity.enums.GenderEnum;
import com.ft.forma.entity.identity.enums.GoalEnum;
import jakarta.persistence.*;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;
import java.util.UUID;

/** One row per user. The row only exists once onboarding is done. */
@Entity
@Table(name = "profiles")
public class Profile {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne
    @JoinColumn(name = "user_id" , nullable = false , unique = true)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private GoalEnum goal;

    @Column(nullable = false)
    @Past
    private LocalDate birthDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private GenderEnum gender;

    @Positive
    @Column(nullable = false)
    private double weight;

    @Positive
    @Column(nullable = false)
    private double height;

    @Min(1)
    @Max(7)
    @Column(nullable = false)
    private int daysPerWeek;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExperienceEnum experience;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EquipmentEnum equipment;

    /** Optional goal weight (kg). */
    @Column(name = "target_weight_kg")
    private Double targetWeightKg;

    protected Profile() {}

    public Profile(User user) {
        this.user = user;
    }

    public void apply(
            GoalEnum goal,
            GenderEnum gender,
            LocalDate birthDate,
            double weight,
            double height,
            int daysPerWeek,
            ExperienceEnum experience,
            EquipmentEnum equipment
    ) {
        this.goal = goal;
        this.gender = gender;
        this.birthDate = birthDate;
        this.weight = weight;
        this.height = height;
        this.daysPerWeek = daysPerWeek;
        this.experience = experience;
        this.equipment = equipment;
    }

    public UUID getId() { return id; }
    public User getUser() { return user; }
    public GoalEnum getGoal() { return goal; }
    public LocalDate getBirthDate() { return birthDate; }
    public GenderEnum getGender() { return gender; }
    public double getWeight() { return weight; }
    public double getHeight() { return height; }
    public int getDaysPerWeek() { return daysPerWeek; }
    public ExperienceEnum getExperience() { return experience; }
    public EquipmentEnum getEquipment() { return equipment; }
    public Double getTargetWeightKg() { return targetWeightKg; }

    public void setWeight(double weight) { this.weight = weight; }
    public void setTargetWeightKg(Double targetWeightKg) { this.targetWeightKg = targetWeightKg; }
}
