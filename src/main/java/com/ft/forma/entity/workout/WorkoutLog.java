package com.ft.forma.entity.workout;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;

import java.util.UUID;

@Entity
public class WorkoutLog {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @ManyToOne
    @JoinColumn(name = "user_id", nullable = false)
    private User user;
}
