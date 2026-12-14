package com.ft.forma.service;

import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.spend.SpendSettings;
import com.ft.forma.dto.AdminSpendDtos.ScopeState;
import com.ft.forma.repository.common.AiSpendPeriodRepository;
import com.ft.forma.repository.common.AiSpendReservationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Admin spend view mapping and validation (3B-3). Repositories mocked: no database. */
class AiSpendAdminServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 13);

    private AiSpendAdminService service(SpendSettings s) {
        return new AiSpendAdminService(mock(AiSpendPeriodRepository.class), mock(AiSpendReservationRepository.class), s, Clock.systemUTC());
    }

    private static ScopeState state(AiSpendAdminService svc, String scope, String reserved, String settled) {
        return svc.state(scope, "DAILY", DAY, new BigDecimal(reserved), new BigDecimal(settled), BigDecimal.ZERO, 0, 0, 0, null);
    }

    @Test
    void stateReflectsCommittedSpendAgainstTheCeiling() {
        AiSpendAdminService svc = service(SpendSettings.of(SpendSettings.Mode.ENFORCE, "10", "100"));
        assertEquals("OK", state(svc, "ALL", "1", "1").state());
        assertEquals("WARNING", state(svc, "ALL", "2", "5.5").state());      // 75% >= 70%
        ScopeState hard = state(svc, "ALL", "4", "6");
        assertEquals("HARD_STOP", hard.state());
        assertEquals(0, BigDecimal.ZERO.compareTo(hard.remainingUsd()));
        assertEquals(0, new BigDecimal("4").compareTo(hard.reservedUsd())); // reserved and settled are reported separately
        assertEquals(0, new BigDecimal("10").compareTo(hard.committedUsd()));
    }

    @Test
    void missingCeilingsAreShownHonestly() {
        AiSpendAdminService enforce = service(SpendSettings.of(SpendSettings.Mode.ENFORCE, null, null));
        assertEquals("UNCONFIGURED", state(enforce, "ALL", "0", "0").state());
        assertEquals("NO_CEILING", state(enforce, AiProviderType.GROQ.name(), "0", "0").state());
        AiSpendAdminService dev = service(SpendSettings.of(SpendSettings.Mode.DEV_UNLIMITED, null, null));
        assertEquals("UNLIMITED", state(dev, "ALL", "0", "0").state());
    }

    @Test
    void aProviderCeilingIsUsedForThatProviderOnly() {
        var daily = new EnumMap<AiProviderType, BigDecimal>(AiProviderType.class);
        daily.put(AiProviderType.GROQ, new BigDecimal("1"));
        SpendSettings base = SpendSettings.of(SpendSettings.Mode.ENFORCE, "10", "100");
        SpendSettings s = new SpendSettings(base.mode(), base.zone(), base.overallDaily(), base.overallMonthly(), daily, base.providerMonthly(),
                base.warnPercents(), base.unknownPolicy(), base.unknownReserveUsd(), base.charsPerToken(), base.tokensPerImage(),
                base.tokensPerMessage(), base.reservationTtl(), base.expiredNoEvent(), base.freePlanMaxAttemptUsd(),
                base.freePaidFallbackAfterThrottle(), base.reapBatch());
        AiSpendAdminService svc = service(s);
        assertEquals("HARD_STOP", state(svc, "GROQ", "0", "1").state());
        assertEquals("NO_CEILING", state(svc, "GEMINI", "0", "1").state());
    }

    @Test
    void badPagingAndFiltersAreRejectedWith400() {
        AiSpendAdminService svc = service(SpendSettings.of(SpendSettings.Mode.ENFORCE, "10", "100"));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> svc.reservationList(-1, 20, null)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> svc.reservationList(0, 1000, null)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> svc.reservationList(0, 20, "EVERYTHING")).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> svc.periodHistory(0, 20, "NOPE", null)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class, () -> svc.periodHistory(0, 20, null, "WEEKLY")).getStatusCode());
    }
}
