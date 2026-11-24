package com.ft.forma.service;

import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.nutrition.NutritionLogRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

@Component
public class NutritionLogCreator {

    private final NutritionLogRepository logRepository;
    private final UserRepository userRepository;

    public NutritionLogCreator(
            NutritionLogRepository logRepository,
            UserRepository userRepository
    ) {
        this.logRepository = logRepository;
        this.userRepository = userRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void create(UUID userId, LocalDate day) {
        logRepository.saveAndFlush(
                new NutritionLog(userRepository.getReferenceById(userId), day)
        );
    }
}
