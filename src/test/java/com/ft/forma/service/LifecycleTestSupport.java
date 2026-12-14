package com.ft.forma.service;

import com.ft.forma.entity.subscription.PlanDefinition;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import com.ft.forma.repository.subscription.SubscriptionTermRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Builds a real lifecycle service over mocked repositories and a catalogue with PRO (active) and MAX (inactive). */
final class LifecycleTestSupport {
    private LifecycleTestSupport() {}

    static PlanCatalogueService catalogue() {
        PlanCatalogueService c = mock(PlanCatalogueService.class);
        when(c.find("PRO")).thenReturn(Optional.of(
                new PlanDefinition("PRO", "Pro", null, true, true, true, 2, "EGP", new BigDecimal("149.00"), new BigDecimal("1490.00"))));
        when(c.find("MAX")).thenReturn(Optional.of(
                new PlanDefinition("MAX", "Max", null, false, false, false, 3, "EGP", null, null)));
        when(c.find("FREE")).thenReturn(Optional.of(
                new PlanDefinition("FREE", "Free", null, true, true, false, 1, "EGP", BigDecimal.ZERO, BigDecimal.ZERO)));
        return c;
    }

    static SubscriptionLifecycleService lifecycle(UserRepository users, SubscriptionAuditRepository audits, Instant now) {
        return lifecycle(users, audits, mock(SubscriptionTermRepository.class), now);
    }

    static SubscriptionLifecycleService lifecycle(UserRepository users, SubscriptionAuditRepository audits,
                                                  SubscriptionTermRepository terms, Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new SubscriptionLifecycleService(users, audits, terms,
                new SubscriptionTermService(catalogue(), ZoneOffset.UTC, clock), clock);
    }
}
