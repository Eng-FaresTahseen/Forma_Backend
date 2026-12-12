package com.ft.forma.service;

import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.common.ImageUsageRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Quota rules. The repository is a Mockito fake whose reserve() is atomic like the SQL
 * (compare-and-increment under one lock), so the concurrency test proves the SERVICE logic only.
 * It is NOT a test of PostgreSQL's INSERT .. ON CONFLICT .. WHERE: run the checklist item for that.
 */
class ImageQuotaServiceTest {

    private final UUID user = UUID.randomUUID();

    private ImageUsageRepository atomicFake(AtomicInteger counter) {
        ImageUsageRepository repo = mock(ImageUsageRepository.class);
        Object lock = new Object();
        when(repo.reserve(any(), any(LocalDate.class), anyInt())).thenAnswer(inv -> {
            int limit = inv.getArgument(2);
            synchronized (lock) {
                if (counter.get() < limit) { counter.incrementAndGet(); return 1; }
                return 0;
            }
        });
        doAnswer(inv -> { synchronized (lock) { counter.updateAndGet(c -> Math.max(0, c - 1)); } return null; })
                .when(repo).decrement(any(), any());
        when(repo.findCount(any(), any())).thenAnswer(inv -> java.util.Optional.of(counter.get()));
        return repo;
    }

    @Test
    void freeHasNoAnalysesAndNeverTouchesTheStore() {
        ImageUsageRepository repo = mock(ImageUsageRepository.class);
        ImageQuotaService q = new ImageQuotaService(repo, "UTC", 0, 5);
        assertFalse(q.reserve(user, UserPlan.FREE));
        verifyNoMoreInteractions(repo);
        assertEquals(0, q.dailyLimit(UserPlan.FREE));
        assertEquals(5, q.dailyLimit(UserPlan.PREMIUM));
    }

    @Test
    void premiumStopsAtTheLimitAndRefundGivesOneBack() {
        AtomicInteger counter = new AtomicInteger();
        ImageQuotaService q = new ImageQuotaService(atomicFake(counter), "UTC", 0, 2);
        assertTrue(q.reserve(user, UserPlan.PREMIUM));
        assertTrue(q.reserve(user, UserPlan.PREMIUM));
        assertFalse(q.reserve(user, UserPlan.PREMIUM));
        assertEquals(0, q.status(user, UserPlan.PREMIUM).remaining());

        q.refund(user);
        assertEquals(1, q.status(user, UserPlan.PREMIUM).remaining());
        assertTrue(q.reserve(user, UserPlan.PREMIUM));
    }

    @Test
    void parallelRequestsCanNeverGoOverTheLimit() throws Exception {
        AtomicInteger counter = new AtomicInteger();
        ImageQuotaService q = new ImageQuotaService(atomicFake(counter), "UTC", 0, 5);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger granted = new AtomicInteger();
        java.util.List<Future<?>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            fs.add(pool.submit(() -> {
                go.await();
                if (q.reserve(user, UserPlan.PREMIUM)) granted.incrementAndGet();
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : fs) f.get(10, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(5, granted.get());
        assertEquals(5, counter.get());
    }

    @Test
    void aBadTimezoneSettingFallsBackToUtc() {
        assertDoesNotThrow(() -> new ImageQuotaService(mock(ImageUsageRepository.class), "Not/AZone", 0, 5));
    }
}
