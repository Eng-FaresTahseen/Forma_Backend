package com.ft.forma.service;

import com.ft.forma.entity.identity.UserPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** What each plan gets. Everything is set in application.properties / environment variables. */
@Component
public class CoachPlans {

    private static final Logger log = LoggerFactory.getLogger(CoachPlans.class);

    public record PlanLimits(
            String name,
            int dailyMessages,
            int historyTurns,
            int maxOutputTokens,
            String model,
            String thinkingLevel   // "" = model default
    ) {}

    private final PlanLimits free;
    private final PlanLimits premium;

    public CoachPlans(
            @Value("${coach.model:gemini-3.5-flash-lite}") String model,
            @Value("${coach.thinking-level:}") String thinkingLevel,

            @Value("${coach.free.daily-messages:10}") int freeDaily,
            @Value("${coach.free.history-turns:6}") int freeHistory,
            @Value("${coach.free.max-output-tokens:800}") int freeTokens,

            @Value("${coach.premium.daily-messages:100}") int premiumDaily,
            @Value("${coach.premium.history-turns:12}") int premiumHistory,
            @Value("${coach.premium.max-output-tokens:1500}") int premiumTokens,
            @Value("${coach.premium.model:}") String premiumModel,
            @Value("${coach.premium.thinking-level:}") String premiumThinking
    ) {
        String baseModel = orDefault(model, "gemini-3.5-flash-lite");
        String baseThinking = clean(thinkingLevel);

        this.free = new PlanLimits("FREE",
                atLeast1(freeDaily), atLeast1(freeHistory), atLeast1(freeTokens),
                baseModel, baseThinking);

        // Premium falls back to the free model/thinking unless it has its own.
        this.premium = new PlanLimits("PRO",
                atLeast1(premiumDaily), atLeast1(premiumHistory), atLeast1(premiumTokens),
                orDefault(premiumModel, baseModel),
                clean(premiumThinking).isEmpty() ? baseThinking : clean(premiumThinking));

        // A typo in an environment variable could silently make Premium worse than Free.
        if (premium.dailyMessages() <= free.dailyMessages()
                || premium.historyTurns() < free.historyTurns()
                || premium.maxOutputTokens() < free.maxOutputTokens()) {
            log.warn("PRO is not better than FREE (messages/day {} vs {}, history turns {} vs {}, "
                            + "max output tokens {} vs {}). Check the COACH_PRO_* (or legacy COACH_PREMIUM_*) and COACH_FREE_* settings.",
                    premium.dailyMessages(), free.dailyMessages(),
                    premium.historyTurns(), free.historyTurns(),
                    premium.maxOutputTokens(), free.maxOutputTokens());
        }
    }

    public PlanLimits forPlan(UserPlan plan) {
        return plan == UserPlan.PRO ? premium : free;
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static String orDefault(String s, String fallback) {
        String c = clean(s);
        return c.isEmpty() ? fallback : c;
    }

    private static int atLeast1(int v) {
        return Math.max(1, v);
    }
}
