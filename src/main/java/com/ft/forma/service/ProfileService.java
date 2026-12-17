package com.ft.forma.service;

import com.ft.forma.dto.NutritionDtos.GoalDto;
import com.ft.forma.dto.ProfileDtos.*;
import com.ft.forma.dto.WorkoutDtos.PlanDto;
import com.ft.forma.entity.identity.Profile;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.nutrition.NutritionGoal;
import com.ft.forma.logic.NutritionCalculator;
import com.ft.forma.logic.NutritionCalculator.Targets;
import com.ft.forma.logic.PlanGenerator;
import com.ft.forma.repository.identity.ProfileRepository;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.nutrition.NutritionGoalRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
public class ProfileService {

    private final ProfileRepository profileRepository;
    private final NutritionGoalRepository goalRepository;
    private final UserRepository userRepository;
    private final WorkoutPlanService planService;

    public ProfileService(
            ProfileRepository profileRepository,
            NutritionGoalRepository goalRepository,
            UserRepository userRepository,
            WorkoutPlanService planService
    ) {
        this.profileRepository = profileRepository;
        this.goalRepository = goalRepository;
        this.userRepository = userRepository;
        this.planService = planService;
    }

    /**
     * 404 until onboarding is done. This single rule decides whether the
     * app shows onboarding or Home.
     */
    @Transactional(readOnly = true)
    public ProfileDto me(UUID userId) {
        return profileRepository.findByUser_Id(userId)
                .map(ProfileDto::from)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Onboarding is not finished yet."));
    }

    /** Set or clear a user's optional target weight. Onboarding must already be complete. */
    @Transactional
    public ProfileDto setTargetWeight(UUID userId, Double targetWeightKg) {
        Profile profile = profileRepository.findByUser_Id(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Onboarding is not finished yet."));
        profile.setTargetWeightKg(targetWeightKg);
        return ProfileDto.from(profileRepository.save(profile));
    }

    /** Profile + nutrition goal + workout plan in ONE transaction. Calling again replaces them. */
    @Transactional
    public OnboardingResponse onboard(UUID userId, OnboardingRequest r) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Please log in again."));

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        int age = Period.between(r.birthDate(), today).getYears();
        if (age < 10 || age > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please enter a valid birth date.");
        }

        Profile profile = profileRepository.findByUser_Id(userId).orElseGet(() -> new Profile(user));
        profile.apply(
                r.goal(), r.gender(), r.birthDate(),
                r.weightKg(), r.heightCm(), r.daysPerWeek(),
                r.experience(), r.equipment()
        );
        profile = profileRepository.save(profile);

        Targets t = NutritionCalculator.compute(
                r.goal(), r.gender(), r.birthDate(),
                r.weightKg(), r.heightCm(), r.daysPerWeek(), today
        );
        NutritionGoal goal = goalRepository.findByUser_Id(userId).orElseGet(() -> new NutritionGoal(user));
        goal.set(t.proteinG(), t.carbsG(), t.fatG(), t.waterMl());
        goal = goalRepository.save(goal);

        PlanDto plan = planService.replaceWithGenerated(
                user,
                PlanGenerator.generate(r.goal(), r.experience(), r.equipment(), r.daysPerWeek())
        );

        return new OnboardingResponse(ProfileDto.from(profile), GoalDto.from(goal), plan);
    }
}
