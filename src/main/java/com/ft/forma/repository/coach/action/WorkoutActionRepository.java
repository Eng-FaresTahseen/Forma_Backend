package com.ft.forma.repository.coach.action;

import com.ft.forma.entity.coach.action.WorkoutAction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface WorkoutActionRepository extends JpaRepository<WorkoutAction, UUID> {
}
