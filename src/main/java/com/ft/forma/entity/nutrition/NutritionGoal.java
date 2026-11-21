package com.ft.forma.entity.nutrition;

import com.ft.forma.entity.identity.User;
import jakarta.persistence.*;

import java.util.UUID;

@Entity
public class NutritionGoal {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne
    @JoinColumn(name = "user_id" , nullable = false , unique = true)
    private User user;
}
