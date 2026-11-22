package com.ft.forma.entity.nutrition;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "nutrition_goals")
public class NutritionGoal {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Positive
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal fatGrams;

    @Positive
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal carbsGrams;

    @Positive
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal proteinGrams;

    @Positive
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal waterMl;

}