package com.ft.forma.entity.nutrition;

import com.ft.forma.entity.identity.User;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(
        name = "nutrition_logs",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_nutrition_log_user_date",
                        columnNames = {"user_id", "log_date"}
                )
        }
)
public class NutritionLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @NotNull
    @Column(name = "log_date", nullable = false)
    private LocalDate logDate;

    @NotNull
    @PositiveOrZero
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal fatGrams = BigDecimal.ZERO;

    @NotNull
    @PositiveOrZero
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal carbsGrams = BigDecimal.ZERO;

    @NotNull
    @PositiveOrZero
    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal proteinGrams = BigDecimal.ZERO;

    @NotNull
    @PositiveOrZero
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal waterMl = BigDecimal.ZERO;

    protected NutritionLog() {}

    public NutritionLog(User user, LocalDate logDate) {
        this.user = user;
        this.logDate = logDate;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public LocalDate getLogDate() {
        return logDate;
    }

    public BigDecimal getFatGrams() {
        return fatGrams;
    }

    public BigDecimal getCarbsGrams() {
        return carbsGrams;
    }

    public BigDecimal getProteinGrams() {
        return proteinGrams;
    }

    public BigDecimal getWaterMl() {
        return waterMl;
    }

    public void addNutrition(
            BigDecimal fat,
            BigDecimal carbs,
            BigDecimal protein
    ) {
        this.fatGrams = this.fatGrams.add(fat);
        this.carbsGrams = this.carbsGrams.add(carbs);
        this.proteinGrams = this.proteinGrams.add(protein);
    }

    /** Reset the day's macros to 0 (water is kept). */
    public void resetMacros() {
        this.fatGrams = BigDecimal.ZERO;
        this.carbsGrams = BigDecimal.ZERO;
        this.proteinGrams = BigDecimal.ZERO;
    }

    public void addWater(BigDecimal water) {
        this.waterMl = this.waterMl.add(water);
    }
}