package com.ft.forma.service;

import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.common.ImageUsageRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Daily food-photo analysis quota (separate from the chat quota). "Today" follows
 * coach.quota-timezone. Limits: coach.image.free.daily (default 0) and coach.image.premium.daily
 * (default 5) and coach.image.max.daily (MAX, default 15, provisional). The caller passes the SERVER-side effective plan, never one sent by the app.
 */
@Service
public class ImageQuotaService {

    /** used = analyses counted today; remaining = max(0, dailyLimit - used). */
    public record Status(int used, int remaining, int dailyLimit) {}

    private final ImageUsageRepository repository;
    private final ZoneId zone;
    private final int freeDaily;
    private final int premiumDaily;
    private final int maxDaily;

    /** Pre-MAX signature; MAX gets its provisional default of 15 a day. */
    public ImageQuotaService(ImageUsageRepository repository, String zoneId, int freeDaily, int premiumDaily) {
        this(repository, zoneId, freeDaily, premiumDaily, 15);
    }

    @Autowired
    public ImageQuotaService(
            ImageUsageRepository repository,
            @Value("${coach.quota-timezone:UTC}") String zoneId,
            @Value("${coach.image.free.daily:0}") int freeDaily,
            @Value("${coach.image.premium.daily:5}") int premiumDaily,
            @Value("${coach.image.max.daily:15}") int maxDaily
    ) {
        this.repository = repository;
        ZoneId z;
        try {
            z = ZoneId.of(zoneId.trim());
        } catch (Exception e) {
            z = ZoneOffset.UTC; // a typo in the setting must not stop the app
        }
        this.zone = z;
        this.freeDaily = Math.max(0, freeDaily);
        this.premiumDaily = Math.max(0, premiumDaily);
        this.maxDaily = Math.max(0, maxDaily);
    }

    public int dailyLimit(UserPlan plan) {
        if (plan == null) return freeDaily;
        return switch (plan) {
            case MAX -> maxDaily;
            case PRO -> premiumDaily;
            case FREE -> freeDaily;
        };
    }

    private LocalDate today() {
        return LocalDate.now(zone);
    }

    /**
     * Atomically takes one analysis. false = the daily limit is reached (or the plan has none);
     * nothing was taken then and there is nothing to refund.
     */
    @Transactional
    public boolean reserve(UUID userId, UserPlan plan) {
        int limit = dailyLimit(plan);
        if (limit <= 0) return false;
        return repository.reserve(userId, today(), limit) == 1;
    }

    /** Gives one analysis back. Call at most once per successful {@link #reserve}. */
    @Transactional
    public void refund(UUID userId) {
        repository.decrement(userId, today());
    }

    @Transactional(readOnly = true)
    public Status status(UUID userId, UserPlan plan) {
        int limit = dailyLimit(plan);
        int used = repository.findCount(userId, today()).orElse(0);
        return new Status(used, Math.max(0, limit - used), limit);
    }
}
