package com.ft.forma.ai.config;

import com.ft.forma.ai.*;
import com.ft.forma.entity.common.AiUsageEvent;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.common.AiUsageEventRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 3B-1: persistence mapping and attempt idempotency (repository mocked: no database). */
class JpaAiUsageRecorderTest {

    private final AiUsageEventRepository repo = mock(AiUsageEventRepository.class);
    private final JpaAiUsageRecorder recorder = new JpaAiUsageRecorder(repo, (p, m, at) -> java.util.Optional.empty());

    private static AiUsageRecorder.UsageRecord record(UUID op, int seq, TokenUsage u, boolean ok, FailureKind f) {
        return new AiUsageRecorder.UsageRecord(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT",
                AiProviderType.GEMINI, "gem", AiCapability.TEXT, ok, f, u, 12, Instant.EPOCH, op, seq);
    }

    @Test
    void mapsEveryUsageFieldToTheEvent() {
        UUID op = UUID.randomUUID();
        recorder.record(record(op, 2, TokenUsage.reported(10, 4, 14, 3, "r-1", "served"), true, null));
        ArgumentCaptor<AiUsageEvent> cap = ArgumentCaptor.forClass(AiUsageEvent.class);
        verify(repo).save(cap.capture());
        AiUsageEvent e = cap.getValue();
        assertEquals(op, e.getOperationId());
        assertEquals(2, e.getAttemptSeq());
        assertEquals("SUCCESS", e.getAttemptStatus());
        assertEquals("ACTUAL", e.getUsageAccuracy());
        assertEquals(10, e.getInputTokens());
        assertEquals(4, e.getOutputTokens());
        assertEquals(14, e.getTotalTokens());
        assertEquals(3, e.getCachedInputTokens());
        assertEquals("served", e.getResolvedModel());
        assertEquals("r-1", e.getProviderRequestId());
    }

    @Test
    void unknownUsageIsStoredAsUnknownWithNullOptionalCounts() {
        recorder.record(record(UUID.randomUUID(), 1, TokenUsage.UNKNOWN, false, FailureKind.RATE_LIMITED));
        ArgumentCaptor<AiUsageEvent> cap = ArgumentCaptor.forClass(AiUsageEvent.class);
        verify(repo).save(cap.capture());
        AiUsageEvent e = cap.getValue();
        assertEquals("UNKNOWN", e.getUsageAccuracy());
        assertEquals("RATE_LIMITED", e.getAttemptStatus());
        assertNull(e.getTotalTokens());
        assertNull(e.getCachedInputTokens());
    }

    @Test
    void estimatedStaysEstimated() {
        recorder.record(record(UUID.randomUUID(), 1, TokenUsage.estimated(5, 5), true, null));
        ArgumentCaptor<AiUsageEvent> cap = ArgumentCaptor.forClass(AiUsageEvent.class);
        verify(repo).save(cap.capture());
        assertEquals("ESTIMATED", cap.getValue().getUsageAccuracy());
    }

    @Test
    void theSameAttemptIsNeverStoredTwice() {
        UUID op = UUID.randomUUID();
        when(repo.existsByOperationIdAndAttemptSeq(op, 1)).thenReturn(false, true);
        AiUsageRecorder.UsageRecord r = record(op, 1, TokenUsage.UNKNOWN, true, null);
        recorder.record(r);
        recorder.record(r); // replay
        verify(repo, times(1)).save(any(AiUsageEvent.class));
    }

    @Test
    void aStorageFailureIsSwallowed() {
        when(repo.save(any())).thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> recorder.record(record(UUID.randomUUID(), 1, TokenUsage.UNKNOWN, true, null)));
    }
}
