package com.ft.forma.ai;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConversationAndHealthTest {

    private static AiMessage u(String t) { return AiMessage.user(t); }
    private static AiMessage a(String t) { return AiMessage.assistant(t); }

    @Test
    void historyStartsWithTheUserAndAlternates() {
        List<AiMessage> out = Conversation.normalize(List.of(a("hello"), u("q1"), a("a1")), "q2", 10);
        assertEquals(3, out.size());
        assertEquals(AiMessage.Role.USER, out.get(0).role());
        assertEquals("q1", out.get(0).text());
        assertEquals("q2", out.get(2).text());
    }

    @Test
    void neighboursWithTheSameRoleAreMerged() {
        List<AiMessage> out = Conversation.normalize(List.of(u("one"), u("two")), "three", 10);
        assertEquals(1, out.size());
        assertEquals("one\ntwo\nthree", out.get(0).text());
    }

    @Test
    void historyIsTrimmedToTheLastTurns() {
        List<AiMessage> h = new ArrayList<>();
        for (int i = 0; i < 10; i++) { h.add(u("u" + i)); h.add(a("a" + i)); }
        List<AiMessage> out = Conversation.normalize(h, "now", 4);
        // the window is the last 4 turns: u8, a8, u9, a9, then the new message
        assertEquals("u8", out.get(0).text());
        assertEquals("now", out.get(out.size() - 1).text());
        assertEquals(5, out.size());
    }

    @Test
    void blankTurnsAreDroppedAndNullHistoryWorks() {
        assertEquals(1, Conversation.normalize(null, "hi", 5).size());
        assertEquals(1, Conversation.normalize(List.of(u("  ")), "hi", 5).size());
    }

    @Test
    void restingNeverShortensALongerRest() {
        TestSupport.MutableClock clock = new TestSupport.MutableClock();
        ProviderHealthTracker h = new ProviderHealthTracker(clock);
        ModelSpec s = RoutingTable.parse("groq:m", TestSupport.detector(), false).get(0);
        h.markRateLimited(s, Duration.ofMinutes(5));
        h.markRateLimited(s, Duration.ofSeconds(1));
        clock.advance(10_000);
        assertFalse(h.isAvailable(s));
        assertTrue(h.restingMillis(s) > 200_000);
    }

    @Test
    void restIsCappedAndExpires() {
        TestSupport.MutableClock clock = new TestSupport.MutableClock();
        ProviderHealthTracker h = new ProviderHealthTracker(clock);
        ModelSpec s = RoutingTable.parse("groq:m", TestSupport.detector(), false).get(0);
        h.markRateLimited(s, Duration.ofDays(2));
        assertTrue(h.restingMillis(s) <= 15 * 60_000L);
        clock.advance(15 * 60_000L + 1);
        assertTrue(h.isAvailable(s));
    }

    @Test
    void authFailureRestsEveryModelOfThatProviderOnly() {
        TestSupport.MutableClock clock = new TestSupport.MutableClock();
        ProviderHealthTracker h = new ProviderHealthTracker(clock);
        List<ModelSpec> l = RoutingTable.parse("groq:a,groq:b,gemini:c", TestSupport.detector(), false);
        h.markAuthFailed(AiProviderType.GROQ, Duration.ofMinutes(10));
        assertFalse(h.isAvailable(l.get(0)));
        assertFalse(h.isAvailable(l.get(1)));
        assertTrue(h.isAvailable(l.get(2)));
    }
}
