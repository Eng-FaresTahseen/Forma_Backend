package com.ft.forma.service;

import com.ft.forma.dto.NutritionGoalRequest;
import com.ft.forma.dto.NutritionGoalResponse;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class NutritionGoalService {

    private final NutritionGoalRepository goalRepository;
    private final UserRepository userRepository;

    public NutritionGoalService(
            NutritionGoalRepository goalRepository,
            UserRepository userRepository
    ) {
        this.goalRepository = goalRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public NutritionGoalResponse getGoal(UUID userId) {

        NutritionGoal goal = goalRepository.findByUser_Id(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Nutrition goal not set"
                ));

        return toResponse(goal);
    }

    @Transactional
    public NutritionGoalResponse saveGoal(
            UUID userId,
            NutritionGoalRequest request
    ) {

        NutritionGoal goal = goalRepository.findByUser_Id(userId)
                .orElse(null);

        if (goal == null) {
            User user = userRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.UNAUTHORIZED,
                            "User not found"
                    ));

            goal = new NutritionGoal(
                    user,
                    request.getFatGrams(),
                    request.getCarbsGrams(),
                    request.getProteinGrams(),
                    request.getWaterMl()
            );

            goal = goalRepository.save(goal);

        } else {
            goal.update(
                    request.getFatGrams(),
                    request.getCarbsGrams(),
                    request.getProteinGrams(),
                    request.getWaterMl()
            );
        }

        return toResponse(goal);
    }

    private NutritionGoalResponse toResponse(NutritionGoal goal) {
        return new NutritionGoalResponse(
                goal.getFatGrams(),
                goal.getCarbsGrams(),
                goal.getProteinGrams(),
                goal.getWaterMl()
        );
    }
}