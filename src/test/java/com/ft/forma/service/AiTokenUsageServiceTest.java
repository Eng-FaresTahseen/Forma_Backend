package com.ft.forma.service;

import com.ft.forma.dto.CoachDtos.TokenUsageSummary;
import com.ft.forma.repository.common.AiUsageEventRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/** 3B-1: aggregation is scoped to the caller and period. Repository mocked. */
class AiTokenUsageServiceTest {

    private final AiUsageEventRepository repo = mock(AiUsageEventRepository.class);
    private final AiTokenUsageService service = new AiTokenUsageService(repo);
    private final UUID user = UUID.randomUUID();
    private final Instant from = Instant.parse("2026-12-13T00:00:00Z");
    private final Instant to = from.plusSeconds(86_400);

    @Test
    void returnsTheCallersTotalsForThePeriod() {
        when(repo.actualTokenTotals(user, from, to)).thenReturn(Collections.singletonList(new Object[]{300L, 90L, 420L, 5L}));
        when(repo.countNonActual(user, from, to)).thenReturn(2L);
        TokenUsageSummary s = service.summary(user, from, to);
        assertEquals(300, s.inputTokens());
        assertEquals(90, s.outputTokens());
        assertEquals(420, s.totalTokens());
        assertEquals(5, s.attemptsWithActualUsage());
        assertEquals(2, s.attemptsWithoutActualUsage());
        assertEquals(from, s.periodStart());
        verify(repo, never()).actualTokenTotals(eq(UUID.randomUUID()), any(), any());
    }

    @Test
    void noRowsMeansZeroTotals() {
        when(repo.actualTokenTotals(user, from, to)).thenReturn(List.of());
        TokenUsageSummary s = service.summary(user, from, to);
        assertEquals(0, s.totalTokens());
        assertEquals(0, s.attemptsWithActualUsage());
    }
}
