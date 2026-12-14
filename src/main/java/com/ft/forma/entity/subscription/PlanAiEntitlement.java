package com.ft.forma.entity.subscription;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Configurable AI entitlements of one plan (table plan_ai_entitlement, Milestone 3C-2A; one row per plan code,
 * keyed like plan_catalogue). Values are DATA edited in the database. NOTHING enforces them yet (3C-2B+); the
 * monthly cost budget is stored but 3B cost accounting is not wired to it. MAX has no row.
 */
@Entity
@Table(name = "plan_ai_entitlement")
public class PlanAiEntitlement {

    @Id
    @Column(name = "plan_code", length = 16, nullable = false, updatable = false)
    private String planCode;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "monthly_total_tokens", nullable = false)
    private long monthlyTotalTokens;

    @Column(name = "monthly_input_tokens")
    private Long monthlyInputTokens;

    @Column(name = "monthly_output_tokens")
    private Long monthlyOutputTokens;

    @Column(name = "monthly_cost_budget_usd", precision = 12, scale = 4, nullable = false)
    private BigDecimal monthlyCostBudgetUsd;

    @Enumerated(EnumType.STRING)
    @Column(name = "coach_access", length = 16, nullable = false)
    private FeatureAccess coachAccess;

    @Enumerated(EnumType.STRING)
    @Column(name = "workout_plan_access", length = 16, nullable = false)
    private FeatureAccess workoutPlanAccess;

    @Enumerated(EnumType.STRING)
    @Column(name = "nutrition_plan_access", length = 16, nullable = false)
    private FeatureAccess nutritionPlanAccess;

    @Enumerated(EnumType.STRING)
    @Column(name = "food_image_access", length = 16, nullable = false)
    private FeatureAccess foodImageAccess;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PlanAiEntitlement() {}

    public PlanAiEntitlement(String planCode, boolean enabled, long monthlyTotalTokens, Long monthlyInputTokens,
                             Long monthlyOutputTokens, BigDecimal monthlyCostBudgetUsd, FeatureAccess coachAccess,
                             FeatureAccess workoutPlanAccess, FeatureAccess nutritionPlanAccess,
                             FeatureAccess foodImageAccess) {
        this.planCode = planCode;
        this.enabled = enabled;
        this.monthlyTotalTokens = monthlyTotalTokens;
        this.monthlyInputTokens = monthlyInputTokens;
        this.monthlyOutputTokens = monthlyOutputTokens;
        this.monthlyCostBudgetUsd = monthlyCostBudgetUsd;
        this.coachAccess = coachAccess;
        this.workoutPlanAccess = workoutPlanAccess;
        this.nutritionPlanAccess = nutritionPlanAccess;
        this.foodImageAccess = foodImageAccess;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public String getPlanCode() { return planCode; }
    public boolean isEnabled() { return enabled; }
    public long getMonthlyTotalTokens() { return monthlyTotalTokens; }
    /** Optional (null = no separate input allowance). */
    public Long getMonthlyInputTokens() { return monthlyInputTokens; }
    /** Optional (null = no separate output allowance). */
    public Long getMonthlyOutputTokens() { return monthlyOutputTokens; }
    public BigDecimal getMonthlyCostBudgetUsd() { return monthlyCostBudgetUsd; }
    public FeatureAccess getCoachAccess() { return coachAccess; }
    public FeatureAccess getWorkoutPlanAccess() { return workoutPlanAccess; }
    public FeatureAccess getNutritionPlanAccess() { return nutritionPlanAccess; }
    public FeatureAccess getFoodImageAccess() { return foodImageAccess; }
    /**
     * Access level for an AI feature id as written by the backend (COACH_CHAT, COACH_SUMMARY, COACH_WORKOUT_PLAN,
     * COACH_NUTRITION_PLAN, FOOD_IMAGE_ANALYSIS); null for an unknown feature (callers must deny).
     */
    public FeatureAccess accessFor(String feature) {
        if (feature == null) return null;
        return switch (feature) {
            case "COACH_CHAT", "COACH_SUMMARY" -> coachAccess;
            case "COACH_WORKOUT_PLAN" -> workoutPlanAccess;
            case "COACH_NUTRITION_PLAN" -> nutritionPlanAccess;
            case "FOOD_IMAGE_ANALYSIS" -> foodImageAccess;
            default -> null;
        };
    }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
