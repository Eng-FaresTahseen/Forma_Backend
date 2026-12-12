package com.ft.forma.ai.scheduler;

import com.ft.forma.ai.*;
import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * The scheduling boundary against an in-memory ticket store and a fake clock. These tests check the
 * gateway's behaviour (bounded wait, release in every path, error reasons). SQL, advisory locks and
 * several real processes are NOT covered here: see LOCAL_VERIFICATION_CHECKLIST.md (2C-1).
 */
class ScheduledAiGatewayTest {

    private static final AiResponse OK = new AiResponse("ok", AiProviderType.GROQ, "m", 1, 1, 5);

    private final FakeTicketStore.FakeClock clock = new FakeTicketStore.FakeClock();
    private final AiRouter router = mock(AiRouter.class);

    /** concurrent, queue, freeQueue, perUser, maxWaitSeconds; summary wait 2s, poll 250ms, leases 10s/75s, head start 15s. */
    private static AiSchedulerSettings settings(int concurrent, int queue, int freeQueue, int perUser, long maxWait) {
        return AiSchedulerSettings.normalized(true, concurrent, queue, freeQueue, perUser, maxWait, 2, 250, 10, 75, 55, 15, 24);
    }

    private ScheduledAiGateway gateway(AiSchedulerSettings s, TicketStore store, ScheduledAiGateway.Sleeper sleeper) {
        return new ScheduledAiGateway(router, store, s, "inst-1", clock, sleeper);
    }

    private ScheduledAiGateway gateway(AiSchedulerSettings s, FakeTicketStore store) {
        return gateway(s, store, clock::advance);
    }

    private static AiRequest request() {
        return new AiRequest("sys", List.of(AiMessage.user("hi")), 100, "", AiCapability.TEXT);
    }

    private static AiRouter.CallContext ctx(UUID user, UserPlan plan, String feature) {
        return new AiRouter.CallContext(user, plan, feature);
    }

    private static AiUnavailableException.Reason reasonOf(Runnable r) {
        return assertThrows(AiUnavailableException.class, r::run).reason();
    }

    private FakeTicketStore.Row ownTicket(FakeTicketStore store) {
        return store.rows.values().stream().filter(r -> "inst-1".equals(r.owner)).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- happy path and release

    @Test
    void runsAtOnceWhenASlotIsFreeAndFreesIt() {
        AiSchedulerSettings s = settings(2, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        when(router.generate(any(), any())).thenReturn(OK);

        AiResponse r = gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request());

        assertSame(OK, r);
        verify(router, times(1)).generate(any(), any());
        assertEquals(AiJobStatus.COMPLETED, store.only().status);
        assertEquals("SUCCESS", store.only().outcome);
        assertEquals(0, store.slotsInUse());
    }

    @Test
    void aProviderFailureReleasesTheSlotAndRethrowsTheSameException() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        AiUnavailableException boom = new AiUnavailableException(AiUnavailableException.Reason.FAILED, "x");
        when(router.generate(any(), any())).thenThrow(boom);

        AiUnavailableException e = assertThrows(AiUnavailableException.class,
                () -> gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_CHAT"), request()));

        assertSame(boom, e); // the router's own reason survives: the service layer maps it as before
        assertEquals(AiJobStatus.FAILED, store.only().status);
        assertEquals(0, store.slotsInUse());
    }

    @Test
    void aContentRefusalAndAnUnexpectedErrorAlsoReleaseTheSlot() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        ScheduledAiGateway g = gateway(s, store);

        when(router.generate(any(), any())).thenThrow(new AiProviderException(FailureKind.BLOCKED, "blocked"));
        assertThrows(AiProviderException.class, () -> g.generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request()));
        assertEquals(0, store.slotsInUse());

        doThrow(new IllegalStateException("bug")).when(router).generate(any(), any());
        assertThrows(IllegalStateException.class, () -> g.generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request()));
        assertEquals(0, store.slotsInUse());
        assertEquals(2, store.byStatus(AiJobStatus.FAILED).size());
    }

    @Test
    void aWaitingRequestRunsAsSoonAsTheSlotIsFreed() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        UUID blocker = store.occupySlot(UserPlan.PREMIUM);
        when(router.generate(any(), any())).thenReturn(OK);
        AtomicBoolean freed = new AtomicBoolean();

        AiResponse r = gateway(s, store, ms -> {
            clock.advance(ms);
            if (freed.compareAndSet(false, true)) store.finish(blocker, AiJobStatus.COMPLETED, "SUCCESS");
        }).generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request());

        assertSame(OK, r);
        assertEquals(AiJobStatus.COMPLETED, ownTicket(store).status);
        assertEquals(0, store.slotsInUse());
    }

    // ---------------------------------------------------------------- bounded waiting and overload

    @Test
    void theWaitIsBoundedAndTheTicketEndsTimedOut() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 2);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        store.occupySlot(UserPlan.PREMIUM); // never finishes during this test

        long start = clock.millis();
        assertEquals(AiUnavailableException.Reason.OVERLOADED,
                reasonOf(() -> gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request())));

        verify(router, never()).generate(any(), any());
        assertEquals(AiJobStatus.TIMED_OUT, ownTicket(store).status);
        assertTrue(clock.millis() - start <= 2_000 + 500, "waited about the 2s maximum, not longer");
        assertEquals(1, store.slotsInUse()); // only the blocker
    }

    @Test
    void aSummaryWaitsLessThanAUserFacingRequest() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20); // summary wait = 2s
        FakeTicketStore store = new FakeTicketStore(clock, s);
        store.occupySlot(UserPlan.PREMIUM);

        long start = clock.millis();
        assertEquals(AiUnavailableException.Reason.OVERLOADED,
                reasonOf(() -> gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_SUMMARY"), request())));
        assertTrue(clock.millis() - start < 5_000);
    }

    @Test
    void aFullQueueRejectsImmediatelyWithoutCallingTheRouter() {
        AiSchedulerSettings s = settings(1, 1, 1, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        store.occupySlot(UserPlan.PREMIUM);
        store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")); // fills the queue (depth 1)

        assertEquals(AiUnavailableException.Reason.OVERLOADED,
                reasonOf(() -> gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_CHAT"), request())));

        verify(router, never()).generate(any(), any());
        assertEquals(1, store.byStatus(AiJobStatus.REJECTED).size());
        assertEquals("QUEUE_FULL", store.byStatus(AiJobStatus.REJECTED).get(0).outcome);
    }

    @Test
    void freeCannotFillTheWholeQueueSoPremiumStillGetsIn() {
        AiSchedulerSettings s = settings(1, 5, 1, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        store.occupySlot(UserPlan.PREMIUM);

        assertEquals(TicketStore.Admission.ACCEPTED,
                store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).admission());
        assertEquals(TicketStore.Admission.QUEUE_FULL,
                store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).admission());
        assertEquals(TicketStore.Admission.ACCEPTED,
                store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_CHAT")).admission());
    }

    @Test
    void aUserWithTooManyJobsInFlightGets429Semantics() {
        AiSchedulerSettings s = settings(4, 10, 8, 1, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        UUID user = UUID.randomUUID();
        store.enqueue(store.ticket(user, UserPlan.FREE, "COACH_CHAT")); // GRANTED, counts as in flight

        assertEquals(AiUnavailableException.Reason.TOO_MANY_REQUESTS,
                reasonOf(() -> gateway(s, store).generate(ctx(user, UserPlan.FREE, "COACH_CHAT"), request())));
        verify(router, never()).generate(any(), any());
        // another user is unaffected
        when(router.generate(any(), any())).thenReturn(OK);
        assertSame(OK, gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request()));
    }

    // ---------------------------------------------------------------- interruption, stale leases

    @Test
    void anInterruptedWaiterCancelsItsTicketAndKeepsTheInterruptFlag() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        store.occupySlot(UserPlan.PREMIUM);

        try {
            assertEquals(AiUnavailableException.Reason.OVERLOADED, reasonOf(() ->
                    gateway(s, store, ms -> { throw new InterruptedException(); })
                            .generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request())));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted(); // never leak the flag into other tests
        }
        assertEquals(AiJobStatus.CANCELLED, ownTicket(store).status);
        verify(router, never()).generate(any(), any());
    }

    @Test
    void aGrantNobodyStartedIsReclaimedAndGivenToTheNextInLine() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        UUID crashedOwner = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).ticketId(); // GRANTED, owner never starts
        UUID waiting = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).ticketId();
        assertEquals(AiJobStatus.QUEUED, store.statusOf(waiting));

        clock.advance(11_000); // grant lease is 10s
        assertEquals(AiJobStatus.GRANTED, store.poll(waiting));

        assertEquals(AiJobStatus.EXPIRED, store.statusOf(crashedOwner));
        assertFalse(store.start(crashedOwner), "an expired grant can never be started late");
        assertEquals(1, store.slotsInUse());
    }

    @Test
    void aRunningLeaseThatRunsOutFreesTheSlotAndALateFinishCannotFreeAnotherJobsSlot() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        UUID stuck = store.occupySlot(UserPlan.PREMIUM);

        clock.advance(76_000); // execution lease is 75s
        UUID next = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).ticketId();

        assertEquals(AiJobStatus.EXPIRED, store.statusOf(stuck));
        assertEquals(AiJobStatus.GRANTED, store.statusOf(next));
        store.finish(stuck, AiJobStatus.COMPLETED, "SUCCESS"); // the slow owner finally returns
        assertEquals(AiJobStatus.EXPIRED, store.statusOf(stuck));
        assertEquals(AiJobStatus.GRANTED, store.statusOf(next)); // untouched
    }

    // ---------------------------------------------------------------- priority and fairness (store rules)

    @Test
    void premiumIsGrantedBeforeAFreeRequestThatArrivedJustBefore() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        UUID blocker = store.occupySlot(UserPlan.FREE);
        UUID free = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).ticketId();
        clock.advance(1_000);
        UUID premium = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_CHAT")).ticketId();

        store.finish(blocker, AiJobStatus.COMPLETED, "SUCCESS");
        store.poll(free);

        assertEquals(AiJobStatus.GRANTED, store.statusOf(premium));
        assertEquals(AiJobStatus.QUEUED, store.statusOf(free));
    }

    @Test
    void aFreeRequestThatWaitedPastTheHeadStartBeatsNewPremiumUnderSustainedLoad() {
        AiSchedulerSettings s = settings(1, 10, 8, 3, 60);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        UUID blocker = store.occupySlot(UserPlan.PREMIUM);
        UUID free = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT")).ticketId();
        clock.advance(16_000); // longer than the 15s head start
        UUID freshPremium = store.enqueue(store.ticket(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_CHAT")).ticketId();

        store.finish(blocker, AiJobStatus.COMPLETED, "SUCCESS");
        store.poll(free);

        assertEquals(AiJobStatus.GRANTED, store.statusOf(free));
        assertEquals(AiJobStatus.QUEUED, store.statusOf(freshPremium));
    }

    // ---------------------------------------------------------------- switches and failure of the store

    @Test
    void disabledSchedulerBypassesTheStoreCompletely() {
        AiSchedulerSettings off = AiSchedulerSettings.normalized(false, 1, 1, 1, 1, 1, 1, 250, 10, 75, 55, 15, 24);
        TicketStore store = mock(TicketStore.class);
        when(router.generate(any(), any())).thenReturn(OK);

        assertSame(OK, gateway(off, store, clock::advance).generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request()));
        verifyNoInteractions(store);
    }

    @Test
    void whenTheStoreIsDownTheRequestFailsClosedWithoutCallingTheProvider() {
        AiSchedulerSettings s = settings(2, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        store.failEnqueue = true;

        assertEquals(AiUnavailableException.Reason.OVERLOADED,
                reasonOf(() -> gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.PREMIUM, "COACH_CHAT"), request())));
        verify(router, never()).generate(any(), any());
    }

    @Test
    void cleanupRemovesOnlyFinishedTicketsPastTheRetention() {
        AiSchedulerSettings s = settings(2, 10, 8, 3, 20);
        FakeTicketStore store = new FakeTicketStore(clock, s);
        when(router.generate(any(), any())).thenReturn(OK);
        gateway(s, store).generate(ctx(UUID.randomUUID(), UserPlan.FREE, "COACH_CHAT"), request());
        store.occupySlot(UserPlan.PREMIUM); // still RUNNING: must survive

        clock.advance(25L * 3_600_000L); // retention is 24h
        assertEquals(1, store.cleanup());
        assertEquals(1, store.rows.size());
    }

    // ---------------------------------------------------------------- concurrency bound

    @Test
    void neverMoreThanTheGlobalLimitRunsAtOnceUnderParallelLoad() throws Exception {
        AiSchedulerSettings s = settings(2, 40, 30, 3, 20);
        FakeTicketStore store = new FakeTicketStore(Clock.systemUTC(), s); // real time for real threads
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxSeen = new AtomicInteger();
        when(router.generate(any(), any())).thenAnswer(inv -> {
            int now = inFlight.incrementAndGet();
            maxSeen.accumulateAndGet(now, Math::max);
            Thread.sleep(30);
            inFlight.decrementAndGet();
            return OK;
        });

        ScheduledAiGateway g = new ScheduledAiGateway(router, store, s, "inst-1", Clock.systemUTC(), Thread::sleep);
        int callers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<AiResponse>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            UserPlan plan = i % 2 == 0 ? UserPlan.PREMIUM : UserPlan.FREE;
            results.add(pool.submit(() -> {
                go.await();
                return g.generate(ctx(UUID.randomUUID(), plan, "COACH_CHAT"), request());
            }));
        }
        go.countDown();
        for (Future<AiResponse> f : results) assertSame(OK, f.get(20, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertTrue(maxSeen.get() <= 2, "at most 2 provider calls at once, saw " + maxSeen.get());
        assertEquals(0, store.slotsInUse());
        assertEquals(callers, store.byStatus(AiJobStatus.COMPLETED).size());
    }
}
