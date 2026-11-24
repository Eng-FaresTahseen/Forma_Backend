package com.ft.forma.service;

import com.ft.forma.dto.AddNutritionRequest;
import com.ft.forma.dto.AddWaterRequest;
import com.ft.forma.dto.NutritionLimits;
import com.ft.forma.dto.NutritionLogResponse;
import com.ft.forma.dto.SetWaterRequest;
import com.ft.forma.entity.nutrition.NutritionLog;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.nutrition.NutritionLogRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class NutritionLogService {

    private static final int DEFAULT_HISTORY_DAYS = 30;
    private static final int MAX_HISTORY_DAYS = 366;

    private final NutritionLogRepository logRepository;
    private final UserRepository userRepository;
    private final NutritionLogCreator logCreator;
    private final Clock clock;

    public NutritionLogService(
            NutritionLogRepository logRepository,
            UserRepository userRepository,
            NutritionLogCreator logCreator,
            Clock clock
    ) {
        this.logRepository = logRepository;
        this.userRepository = userRepository;
        this.logCreator = logCreator;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public NutritionLogResponse getLog(UUID userId, LocalDate date) {
        LocalDate day = resolveDate(date);

        return logRepository.findByUser_IdAndLogDate(userId, day)
                .map(this::toResponse)
                .orElseGet(() -> new NutritionLogResponse(
                        day,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO
                ));
    }

    @Transactional
    public NutritionLogResponse addFood(
            UUID userId,
            LocalDate date,
            AddNutritionRequest request
    ) {
        NutritionLog log = getOrCreate(userId, resolveDate(date));

        requireWithinDailyLimit("fatGrams", log.getFatGrams(),
                request.getFatGrams(), NutritionLimits.MAX_GRAMS_VALUE);
        requireWithinDailyLimit("carbsGrams", log.getCarbsGrams(),
                request.getCarbsGrams(), NutritionLimits.MAX_GRAMS_VALUE);
        requireWithinDailyLimit("proteinGrams", log.getProteinGrams(),
                request.getProteinGrams(), NutritionLimits.MAX_GRAMS_VALUE);

        log.addNutrition(
                request.getFatGrams(),
                request.getCarbsGrams(),
                request.getProteinGrams()
        );

        return toResponse(log);
    }

    @Transactional
    public NutritionLogResponse addWater(
            UUID userId,
            LocalDate date,
            AddWaterRequest request
    ) {
        NutritionLog log = getOrCreate(userId, resolveDate(date));

        requireWithinDailyLimit("waterMl", log.getWaterMl(),
                request.getWaterMl(), NutritionLimits.MAX_WATER_ML_VALUE);

        log.addWater(request.getWaterMl());

        return toResponse(log);
    }

    @Transactional
    public NutritionLogResponse setFood(
            UUID userId,
            LocalDate date,
            AddNutritionRequest request
    ) {
        NutritionLog log = getOrCreate(userId, resolveDate(date));

        log.setNutrition(
                request.getFatGrams(),
                request.getCarbsGrams(),
                request.getProteinGrams()
        );

        return toResponse(log);
    }

    @Transactional
    public NutritionLogResponse setWater(
            UUID userId,
            LocalDate date,
            SetWaterRequest request
    ) {
        NutritionLog log = getOrCreate(userId, resolveDate(date));

        log.setWater(request.getWaterMl());

        return toResponse(log);
    }


    @Transactional(readOnly = true)
    public List<NutritionLogResponse> getHistory(
            UUID userId,
            LocalDate from,
            LocalDate to
    ) {
        LocalDate end = to != null ? to : LocalDate.now(clock);
        LocalDate start = from != null
                ? from
                : end.minusDays(DEFAULT_HISTORY_DAYS - 1);

        if (start.isAfter(end)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "'from' must not be after 'to'"
            );
        }

        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_HISTORY_DAYS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Date range must not exceed " + MAX_HISTORY_DAYS + " days"
            );
        }

        return logRepository
                .findAllByUser_IdAndLogDateBetweenOrderByLogDateDesc(userId, start, end)
                .stream()
                .map(this::toResponse)
                .toList();
    }


    private NutritionLog getOrCreate(UUID userId, LocalDate day) {
        return logRepository.findForUpdate(userId, day)
                .orElseGet(() -> createThenFetch(userId, day));
    }

    private NutritionLog createThenFetch(UUID userId, LocalDate day) {
        if (!userRepository.existsById(userId)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "User not found"
            );
        }

        try {
            logCreator.create(userId, day);
        } catch (DataIntegrityViolationException e) {
            return logRepository.findForUpdate(userId, day)
                    .orElseThrow(() -> e);
        }

        return logRepository.findForUpdate(userId, day)
                .orElseThrow(() -> new IllegalStateException(
                        "Nutrition log missing right after creation"
                ));
    }

    private void requireWithinDailyLimit(
            String field,
            BigDecimal current,
            BigDecimal added,
            BigDecimal max
    ) {
        if (current.add(added).compareTo(max) > 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    field + ": daily total must not exceed " + max.toPlainString()
            );
        }
    }

    private LocalDate resolveDate(LocalDate date) {
        return date != null ? date : LocalDate.now(clock);
    }

    private NutritionLogResponse toResponse(NutritionLog log) {
        return new NutritionLogResponse(
                log.getLogDate(),
                log.getFatGrams(),
                log.getCarbsGrams(),
                log.getProteinGrams(),
                log.getWaterMl()
        );
    }
}