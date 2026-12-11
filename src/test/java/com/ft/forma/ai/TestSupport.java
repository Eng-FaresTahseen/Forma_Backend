package com.ft.forma.ai;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/** Fakes shared by the AI tests. No Spring, no network. */
final class TestSupport {

    private TestSupport() {}

    static final class MutableClock extends Clock {
        private long millis = 1_000_000L;
        void advance(long ms) { millis += ms; }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    /** A provider whose answers are scripted: each call pops the next outcome. */
    static final class FakeProvider implements AiProvider {
        private final AiProviderType type;
        private final boolean configured;
        private final Deque<Object> script = new ArrayDeque<>(); // AiProviderException or String text
        final List<String> modelsCalled = new ArrayList<>();
        final MutableClock clock;
        long msPerCall = 0;

        FakeProvider(AiProviderType type, boolean configured, MutableClock clock) {
            this.type = type;
            this.configured = configured;
            this.clock = clock;
        }

        FakeProvider thenText(String t) { script.add(t); return this; }
        FakeProvider thenFail(FailureKind k) { script.add(new AiProviderException(k, "boom " + k)); return this; }
        FakeProvider thenRateLimit(long retryAfter) {
            script.add(new AiProviderException(FailureKind.RATE_LIMITED, "429", 429, retryAfter));
            return this;
        }

        @Override public AiProviderType type() { return type; }
        @Override public boolean isConfigured() { return configured; }

        @Override
        public AiResponse generate(AiRequest request, String model) {
            modelsCalled.add(model);
            if (msPerCall > 0) clock.advance(msPerCall);
            Object next = script.isEmpty() ? "default-answer" : script.poll();
            if (next instanceof AiProviderException e) throw e;
            return new AiResponse((String) next, type, model, 10, 5, 0);
        }
    }

    static final class RecordingUsage implements AiUsageRecorder {
        final List<UsageRecord> records = new ArrayList<>();
        @Override public void record(UsageRecord r) { records.add(r); }
    }

    static CapabilityDetector detector() { return new CapabilityDetector(Set.of()); }

    static AiRequest request() {
        return new AiRequest("sys", List.of(AiMessage.user("hi")), 100, "", AiCapability.TEXT);
    }
}
