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

    /**
     * Google's immutable account id ("sub") for accounts created through Google Sign-In; null otherwise. Unique, so one
     * Google account can never belong to two users. No setter for request binding (db/migrations/024_google_sign_in.sql).
     */
    @Column(name = "google_sub", unique = true, length = 255)
    private String googleSubject;

    @OneToOne(mappedBy = "user")
    private Profile profile;

    @Column(updatable = false, nullable = false)
    private Instant createdAt;

    /**
     * "PRO" or administrator-assigned "MAX" (legacy "PREMIUM" until migration 013), or empty. Deliberately nullable
     * with no default: the column is added to a table that already has users, and an empty value simply means FREE.
     */
    @Column(name = "subscription_plan", length = 16)
    private String subscriptionPlan;

    /** Empty = no expiry. After this moment a PRO or MAX user is treated as FREE again. */
    @Column(name = "subscription_expires_at")
    private Instant subscriptionExpiresAt;

    /**
     * USER or ADMIN. Never bound from a request body: there is deliberately NO setter. It is
     * changed only by the server-side bootstrap (security/AdminBootstrap) or by a database
     * administrator. columnDefinition lets ddl-auto=update add the column to a table that already
     * has users (they become USER); db/migrations/005_user_roles.sql does the same explicitly.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 16,
            columnDefinition = "varchar(16) not null default 'USER'")
    private UserRole role = UserRole.USER;

    /**
     * Email verification. Never bound from a request body: there is deliberately NO setter. The Java and database defaults
     * are TRUE so that every account that exists before the feature (and any row written by an older instance during a
     * rolling deploy) stays verified; signup explicitly starts a new account unverified (requireEmailVerification()).
     * db/migrations/022_email_verification.sql adds the column and backfills existing users as verified.
     */
    @Column(name = "email_verified", nullable = false, columnDefinition = "boolean not null default true")
    private boolean emailVerified = true;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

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

    public String getGoogleSubject() {
        return googleSubject;
    }

    /** Called only when AuthService creates an account from a verified Google token. */
    public void linkGoogleSubject(String subject) {
        this.googleSubject = subject;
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

    public boolean isEmailVerified() {
        return emailVerified;
    }

    public Instant getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    /** Called by password reset and change password, after each has checked the caller. Takes an already encoded hash. */
    public void changePasswordHash(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
    }

    /** Signup: the account starts unverified and stays so until a valid code is consumed. */
    public void requireEmailVerification() {
        this.emailVerified = false;
        this.emailVerifiedAt = null;
    }

    /** Called only by EmailVerificationService after a valid, unexpired, unused code. */
    public void markEmailVerified(Instant at) {
        this.emailVerified = true;
        this.emailVerifiedAt = at;
    }

    /** The role (never null: a missing value counts as USER). Independent of the plan. */
    public UserRole getRole() {
        return role == null ? UserRole.USER : role;
    }

    /** The plan that applies right now: the stored paid tier (PRO or MAX) while it has not expired, otherwise FREE. */
    public UserPlan getEffectivePlan() {
        boolean active = subscriptionExpiresAt == null || subscriptionExpiresAt.isAfter(Instant.now());
        return active ? PlanCodes.toUserPlan(subscriptionPlan) : UserPlan.FREE;
    }

    /** Stored expiry of the subscription (null = none / no expiry). Read-only for callers. */
    public Instant getSubscriptionExpiresAt() {
        return subscriptionExpiresAt;
    }

    /** True when the stored plan is PRO (or legacy PREMIUM), whether or not it has expired. */
    public boolean hasStoredPro() {
        return PlanCodes.isPro(subscriptionPlan);
    }

    /** True when the stored plan is any paid tier (PRO, legacy PREMIUM or MAX), whether or not it has expired. */
    public boolean hasStoredPaidPlan() {
        return PlanCodes.isPaidTier(subscriptionPlan);
    }

    /** The stored paid plan code normalised (PRO or MAX); null when the user has none (FREE). */
    public String getStoredPaidPlanCode() {
        return hasStoredPaidPlan() ? PlanCodes.normalize(subscriptionPlan) : null;
    }

    /**
     * Writes a paid tier (PRO or MAX) with its expiry. Like {@link #grantPro}, called only by the subscription lifecycle
     * service inside an audited, ADMIN-only transaction. FREE and unknown codes are refused: FREE is {@link #revokePro()}.
     */
    public void grantPlan(String planCode, Instant expiresAt) {
        String code = PlanCodes.normalize(planCode);
        if (!PlanCodes.isPaidTier(code)) throw new IllegalArgumentException("Not a paid plan.");
        this.subscriptionPlan = code;
        this.subscriptionExpiresAt = expiresAt;
    }

    /**
     * The ONLY write path for the plan (Milestone 2C-3). Called by SubscriptionService inside an
     * audited, ADMIN-only transaction; no request DTO is ever mapped onto this entity.
     */
    public void grantPro(Instant expiresAt) {
        this.subscriptionPlan = PlanCodes.PRO;
        this.subscriptionExpiresAt = expiresAt;
    }

    /** Back to FREE: clears plan and expiry (the history lives in subscription_audit). */
    public void revokePro() {
        this.subscriptionPlan = null;
        this.subscriptionExpiresAt = null;
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }
}
