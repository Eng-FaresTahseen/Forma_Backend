package com.ft.forma.service;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiGateway;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoachStatusServiceTest {

    private final UUID userId = UUID.randomUUID();
    private final UserRepository users = mock(UserRepository.class);
    private final PlanEntitlementService entitlements = mock(PlanEntitlementService.class);
    private final AiGateway ai = mock(AiGateway.class);
    private final CoachStatusService service = new CoachStatusService(users, entitlements, ai);
    private final PlanAiEntitlement entitlement = mock(PlanAiEntitlement.class);

    @BeforeEach
    void proUser() {
        User u = mock(User.class);
        when(u.getEffectivePlan()).thenReturn(UserPlan.PRO);
        when(users.findById(userId)).thenReturn(Optional.of(u));
        when(entitlements.findEffective("PRO")).thenReturn(Optional.of(entitlement));
        when(entitlement.accessFor("COACH_CHAT")).thenReturn(FeatureAccess.ENABLED);
        when(ai.hasConfiguredProvider(UserPlan.PRO, AiCapability.TEXT)).thenReturn(true);
    }

    @Test
    void availableWhenEntitledAndConfigured() {
        assertTrue(service.status(userId).available());
        assertEquals("PRO", service.status(userId).plan());
    }

    @Test
    void unavailableWithoutAProvider() {
        when(ai.hasConfiguredProvider(UserPlan.PRO, AiCapability.TEXT)).thenReturn(false);
        assertFalse(service.status(userId).available());
    }

    @Test
    void unavailableWhenThePlanHasNoCoach() {
        when(entitlement.accessFor("COACH_CHAT")).thenReturn(FeatureAccess.DISABLED);
        assertFalse(service.status(userId).available());
        when(entitlements.findEffective("PRO")).thenReturn(Optional.empty());
        assertFalse(service.status(userId).available());
    }
}
