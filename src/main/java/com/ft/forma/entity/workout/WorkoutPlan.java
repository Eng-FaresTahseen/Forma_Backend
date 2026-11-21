package com.ft.forma.entity.workout;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;

import java.util.UUID;

@Entity
public class WorkoutPlan {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @OneToOne
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;
}
