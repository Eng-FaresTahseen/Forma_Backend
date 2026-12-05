package com.ft.forma.service;

import com.ft.forma.service.GeminiKeyPool.PoolKey;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Plain unit tests (no Spring, no network) for the Gemini key pool. */
class GeminiKeyPoolTest {

    private static List<Integer> numbers(List<PoolKey> keys) {
        List<Integer> out = new ArrayList<>();
        for (PoolKey k : keys) out.add(k.number());
        return out;
    }

    @Test
    void splitsOnCommaSemicolonAndSpacesAndDropsDuplicates() {
        GeminiKeyPool pool = new GeminiKeyPool("a, b;c  d,,a", 60, 600);
        assertEquals(4, pool.size());
        assertFalse(pool.isEmpty());
    }

    @Test
    void noKeysMeansAnEmptyPool() {
        assertTrue(new GeminiKeyPool("", 60, 600).isEmpty());
        assertTrue(new GeminiKeyPool("  ", 60, 600).isEmpty());
        assertTrue(new GeminiKeyPool("", 60, 600).attemptOrder().isEmpty());
    }

    @Test
    void everyRequestStartsOnTheNextKey() {
        GeminiKeyPool pool = new GeminiKeyPool("a,b,c", 60, 600);
        assertEquals(1, pool.attemptOrder().get(0).number());
        assertEquals(2, pool.attemptOrder().get(0).number());
        assertEquals(3, pool.attemptOrder().get(0).number());
        assertEquals(1, pool.attemptOrder().get(0).number());
    }

    @Test
    void aKeyThatHitItsQuotaIsSkipped() {
        GeminiKeyPool pool = new GeminiKeyPool("a,b,c", 60, 600);
        PoolKey second = pool.attemptOrder().get(1);          // key #2
        pool.markRateLimited(second);
        for (int i = 0; i < 6; i++) {
            assertFalse(numbers(pool.attemptOrder()).contains(2));
        }
    }

    @Test
    void aRejectedKeyIsSkipped() {
        GeminiKeyPool pool = new GeminiKeyPool("a,b,c", 60, 600);
        PoolKey first = pool.attemptOrder().get(0);           // key #1
        pool.markInvalid(first, 400, "API key not valid");
        for (int i = 0; i < 6; i++) {
            assertFalse(numbers(pool.attemptOrder()).contains(1));
        }
    }

    @Test
    void ifEveryKeyIsRestingAllAreStillOffered() {
        GeminiKeyPool pool = new GeminiKeyPool("a,b", 60, 600);
        for (PoolKey k : pool.attemptOrder()) pool.markRateLimited(k);
        assertEquals(2, pool.attemptOrder().size());
    }
}
