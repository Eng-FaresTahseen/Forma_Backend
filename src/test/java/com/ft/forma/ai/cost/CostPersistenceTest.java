package com.ft.forma.ai.cost;

import com.ft.forma.ai.*;
import com.ft.forma.ai.config.AiPriceSeeder;
import com.ft.forma.ai.config.JpaAiUsageRecorder;
import com.ft.forma.ai.config.JpaPricingCatalogue;
import com.ft.forma.entity.common.AiModelPrice;
import com.ft.forma.entity.common.AiUsageEvent;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.common.AiModelPriceRepository;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.service.AiCostReportService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 3B-2: price snapshots, catalogue windows, seeding and aggregation. Repositories mocked: no DB. */
class CostPersistenceTest {

    private static final Instant T1 = Instant.parse("2026-12-13T10:00:00Z");
    private static final Instant T2 = Instant.parse("2027-02-01T10:00:00Z");

    private static AiModelPrice row(String version, String in, String out, Instant from, Instant to) {
        return new AiModelPrice("GEMINI", "gem", version, new BigDecimal(in), null, null, new BigDecimal(out),
                "USD", from, to, "src", null, true, null);
    }

    private static AiUsageRecorder.UsageRecord rec(Instant at) {
        return new AiUsageRecorder.UsageRecord(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT", AiProviderType.GEMINI, "gem",
                AiCapability.TEXT, true, null, TokenUsage.reported(1_000_000, 0, null, null, null, null), 5, at,
                UUID.randomUUID(), 1);
    }

    @Test
    void anEventKeepsItsCostAndRateSnapshotAfterThePriceIsUpdated() {
        AiModelPriceRepository prices = mock(AiModelPriceRepository.class);
        AiModelPrice v1 = row("v1", "1.00", "1.00", Instant.parse("2026-01-01T00:00:00Z"), T2);   // closed at T2
        AiModelPrice v2 = row("v2", "5.00", "5.00", T2, null);
        when(prices.findByProviderAndModelAndEnabledTrue("GEMINI", "gem")).thenReturn(List.of(v1, v2));
        AiUsageEventRepository events = mock(AiUsageEventRepository.class);
        JpaAiUsageRecorder recorder = new JpaAiUsageRecorder(events, new JpaPricingCatalogue(prices));

        recorder.record(rec(T1));
        recorder.record(rec(T2.plusSeconds(1)));

        ArgumentCaptor<AiUsageEvent> cap = ArgumentCaptor.forClass(AiUsageEvent.class);
        verify(events, times(2)).save(cap.capture());
        AiUsageEvent old = cap.getAllValues().get(0), fresh = cap.getAllValues().get(1);
        assertEquals("v1", old.getPriceVersion());
        assertEquals(0, new BigDecimal("1").compareTo(old.getCostUsd()));
        assertEquals(0, new BigDecimal("1").compareTo(old.getRateInputPer1m()));
        assertEquals("CALCULATED", old.getCostStatus());
        assertEquals("v2", fresh.getPriceVersion());
        assertEquals(0, new BigDecimal("5").compareTo(fresh.getCostUsd()));
        // the stored snapshot is on the event row itself, so editing ai_model_price cannot rewrite it
    }

    @Test
    void aFailingPriceLookupMeansUnknownNotFree() {
        AiModelPriceRepository prices = mock(AiModelPriceRepository.class);
        when(prices.findByProviderAndModelAndEnabledTrue(any(), any())).thenThrow(new IllegalStateException("db"));
        AiUsageEventRepository events = mock(AiUsageEventRepository.class);
        new JpaAiUsageRecorder(events, new JpaPricingCatalogue(prices)).record(rec(T1));
        ArgumentCaptor<AiUsageEvent> cap = ArgumentCaptor.forClass(AiUsageEvent.class);
        verify(events).save(cap.capture());
        assertEquals("UNKNOWN", cap.getValue().getCostStatus());
        assertNull(cap.getValue().getCostUsd());
    }

    @Test
    void disabledOrFutureVersionsAreNotUsed() {
        AiModelPriceRepository prices = mock(AiModelPriceRepository.class);
        when(prices.findByProviderAndModelAndEnabledTrue("GEMINI", "gem"))
                .thenReturn(List.of(row("future", "9", "9", T2, null)));
        assertTrue(new JpaPricingCatalogue(prices).find("GEMINI", "gem", T1).isEmpty());
    }

    @Test
    void seederInsertsOnlyMissingVerifiedPricesIncludingCurrentGroqModels() {
        AiModelPriceRepository prices = mock(AiModelPriceRepository.class);
        when(prices.existsByProviderAndModelAndVersion(any(), any(), any())).thenReturn(false);

        new AiPriceSeeder(prices).run(null);

        ArgumentCaptor<AiModelPrice> cap = ArgumentCaptor.forClass(AiModelPrice.class);
        verify(prices, times(4)).save(cap.capture());
        List<AiModelPrice> seeded = cap.getAllValues();

        assertEquals(1, seeded.stream().filter(p -> p.getProvider().equals("GEMINI")).count());
        assertEquals(2, seeded.stream().filter(p -> p.getProvider().equals("GROQ")).count());
        assertEquals(1, seeded.stream().filter(p -> p.getProvider().equals("OPENROUTER")).count());
        assertTrue(seeded.stream().anyMatch(p -> p.getProvider().equals("GROQ")
                && p.getModel().equals("openai/gpt-oss-20b")));
        assertTrue(seeded.stream().anyMatch(p -> p.getProvider().equals("GROQ")
                && p.getModel().equals("openai/gpt-oss-120b")));
        assertFalse(seeded.stream().anyMatch(p -> p.getProvider().equals("GROQ")
                && (p.getModel().contains("llama-3.1") || p.getModel().contains("llama-3.3"))),
                "Retired Groq Llama routes must not be seeded as current prices");

        // A second run must leave existing versioned prices untouched.
        reset(prices);
        when(prices.existsByProviderAndModelAndVersion(any(), any(), any())).thenReturn(true);
        new AiPriceSeeder(prices).run(null);
        verify(prices, never()).save(any());
    }

    @Test
    void aggregatesSplitKnownCostFromUnknownAndNeverFoldUnknownIntoZeroSilently() {
        AiUsageEventRepository events = mock(AiUsageEventRepository.class);
        Instant from = T1, to = T2;
        when(events.costByProviderModel(from, to)).thenReturn(List.<Object[]>of(
                new Object[]{"GEMINI", "gem", 10L, new BigDecimal("0.5"), new BigDecimal("1.5"), 2L, 1L, 9000L, 800L},
                new Object[]{"GROQ", "llama-3.1-8b-instant", 4L, null, null, 4L, 0L, null, null}));
        List<CostBucket> out = new AiCostReportService(events).byProviderModel(from, to);
        assertEquals("GEMINI:gem", out.get(0).key());
        assertEquals(0, new BigDecimal("2.0").compareTo(out.get(0).knownCostUsd()));
        assertEquals(2, out.get(0).unknownCostAttempts());
        assertEquals(1, out.get(0).noUsageAttempts());
        CostBucket groq = out.get(1);
        assertEquals(0, BigDecimal.ZERO.compareTo(groq.knownCostUsd()));
        assertEquals(4, groq.unknownCostAttempts()); // visible, not hidden inside a $0 total
    }

    @Test
    void totalOfAnEmptyPeriodIsZeroWithNoAttempts() {
        AiUsageEventRepository events = mock(AiUsageEventRepository.class);
        when(events.costTotal(T1, T2)).thenReturn(List.of());
        CostBucket b = new AiCostReportService(events).total(T1, T2);
        assertEquals(0, b.attempts());
        assertEquals(0, BigDecimal.ZERO.compareTo(b.knownCostUsd()));
    }
}
