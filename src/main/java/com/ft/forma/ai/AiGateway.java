package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;

/**
 * The single boundary every AI operation goes through (Milestone 2C-1).
 *
 * Feature services (coach chat, conversations, summaries, food analysis) depend on THIS interface,
 * never on a concrete router. Two implementations exist:
 *  - {@link AiRouter}: provider selection, fallback and usage recording (unchanged);
 *  - {@code ai.scheduler.ScheduledAiGateway}: the @Primary bean that waits for a shared,
 *    PostgreSQL-coordinated turn (Premium priority + Free aging) and then delegates to the router.
 */
public interface AiGateway {

    /** Runs one AI operation. Same contract and exceptions as {@link AiRouter#generate}. */
    AiResponse generate(AiRouter.CallContext ctx, AiRequest request);

    /** True when at least one model with a key exists for this plan and capability. */
    boolean hasConfiguredProvider(UserPlan plan, AiCapability capability);
}
