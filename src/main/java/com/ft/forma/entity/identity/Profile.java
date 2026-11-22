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

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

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


}
