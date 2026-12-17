package com.ft.forma.service;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiGateway;
import com.ft.forma.dto.CoachDtos.CoachStatusResponse;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.repository.identity.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Can the coach answer this user at all? Plan entitlement plus a configured provider. Used-up allowances are not
 * "unavailable" (see /api/coach/usage) and no provider is called.
 */
@Service
public class CoachStatusService {

    private final UserRepository users;
    private final PlanEntitlementService entitlements;
    private final AiGateway ai;

    public CoachStatusService(UserRepository users, PlanEntitlementService entitlements, AiGateway ai) {
        this.users = users;
        this.entitlements = entitlements;
        this.ai = ai;
    }

    public CoachStatusResponse status(UUID userId) {
        UserPlan plan = users.findById(userId)
                .map(User::getEffectivePlan)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in again."));
        boolean entitled = entitlements.findEffective(plan.name())
                .map(e -> e.accessFor("COACH_CHAT"))
                .map(FeatureAccess::isAllowed)
                .orElse(false);
        return new CoachStatusResponse(entitled && ai.hasConfiguredProvider(plan, AiCapability.TEXT), plan.name());
    }
}
