package com.ft.forma.service;

import com.ft.forma.dto.AdminAnalyticsDtos;
import com.ft.forma.dto.SubscriptionDtos;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Parameter validation and DTO safety. The SQL aggregates themselves are local-checklist items. */
class AdminAnalyticsServiceTest {

    private final AdminQueryRepository queries = mock(AdminQueryRepository.class);
    private final AdminAnalyticsService service = new AdminAnalyticsService(queries,
            mock(SubscriptionAuditRepository.class), Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC));

    private void bad(Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(400, e.getStatusCode().value());
    }

    @Test
    void pageSizeSortAndFiltersAreBounded() {
        bad(() -> service.users(0, 101, null, null, null, null, null, null, null, null));
        bad(() -> service.users(0, 0, null, null, null, null, null, null, null, null));
        bad(() -> service.users(-1, 10, null, null, null, null, null, null, null, null));
        bad(() -> service.users(0, 10, null, null, null, null, null, null, "passwordHash", null));
        bad(() -> service.users(0, 10, null, null, null, null, null, null, "email", "sideways"));
        bad(() -> service.users(0, 10, null, "GOLD", null, null, null, null, null, null));
        bad(() -> service.users(0, 10, "x".repeat(101), null, null, null, null, null, null, null));
        verifyNoInteractions(queries);
    }

    @Test
    void dateRangesAreValidated() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        bad(() -> service.registrations(d, d.minusDays(1), "day"));
        bad(() -> service.registrations(d.minusDays(400), d, "day"));
        bad(() -> service.registrations(d, d, "hour"));
        bad(() -> service.registrations(d, LocalDate.of(2027, 1, 5), "day"));
        bad(() -> service.dashboard(0));
        bad(() -> service.dashboard(367));
        bad(() -> service.ai(d.minusDays(400), d, null, null, null, null, null, null, null));
    }

    @Test
    void aiFilterValuesAreWhitelistedOrSafeTokens() {
        bad(() -> service.ai(null, null, "x'; drop table users;--", null, null, null, null, null, null));
        bad(() -> service.ai(null, null, null, null, "ENTERPRISE", null, null, null, null));
        bad(() -> service.ai(null, null, null, null, null, null, "AUDIO", null, null));
        verifyNoInteractions(queries);
    }

    @Test
    void validAiQueryUsesUppercasedFilters() {
        service.ai(null, null, "gemini", "gemini-x/y:free", "premium", null, "vision", false, "rate_limited");
        verify(queries).aiTotals(argThat(f -> "GEMINI".equals(f.provider()) && "PREMIUM".equals(f.plan())
                && "VISION".equals(f.capability()) && "RATE_LIMITED".equals(f.failureKind())
                && "gemini-x/y:free".equals(f.model()) && Boolean.FALSE.equals(f.success())));
    }

    @Test
    void adminResponseTypesCarryNoSecretsOrHealthData() {
        Set<String> forbidden = Set.of("passwordhash", "password", "refreshtoken", "accesstoken", "jwt", "secret",
                "prompt", "imagedata", "base64", "weight", "height", "calories");
        List<Class<?>> types = new java.util.ArrayList<>();
        for (Class<?> c : AdminAnalyticsDtos.class.getDeclaredClasses()) types.add(c);
        for (Class<?> c : SubscriptionDtos.class.getDeclaredClasses()) types.add(c);
        for (Class<?> t : types) {
            if (!t.isRecord()) continue;
            for (RecordComponent rc : t.getRecordComponents()) {
                String n = rc.getName().toLowerCase(Locale.ROOT);
                for (String f : forbidden) assertFalse(n.contains(f), t.getSimpleName() + "." + rc.getName());
            }
        }
    }
}
