package com.ft.forma.entity.progress;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** The user's own BODY weight, one row per day. (workout_logs.weightKg is the weight lifted.) */
@Entity
@Table(
        name = "weight_logs",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_weight_log_user_date",
                columnNames = {"user_id", "log_date"}
        )
)
public class WeightLog {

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
    @Positive
    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal weightKg;

    protected WeightLog() {}

    public WeightLog(User user, LocalDate logDate, BigDecimal weightKg) {
        this.user = user;
        this.logDate = logDate;
        this.weightKg = weightKg;
    }

    public void setWeightKg(BigDecimal weightKg) {
        this.weightKg = weightKg;
    }

    public UUID getId() { return id; }
    public User getUser() { return user; }
    public LocalDate getLogDate() { return logDate; }
    public BigDecimal getWeightKg() { return weightKg; }
}
