package com.ft.forma.service;

import com.ft.forma.entity.identity.UserPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What each plan gets. Everything is set in application.properties / environment variables. The per-request limits of a plan
 * are its max output tokens (the size of one answer, which also sizes the quota reservation) and its history turns (how much
 * earlier conversation one request carries); the daily message count is the per-day ceiling. MAX falls back to the PRO model
 * and thinking level unless it has its own.
 */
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
    private final PlanLimits max;

    /** Initial MAX limits when nothing is configured: provisional, about 2-3x PRO (see docs/AI_PLANS_AND_ENTITLEMENTS.md). */
    static final int MAX_DEFAULT_DAILY = 300;
    static final int MAX_DEFAULT_HISTORY = 20;
    static final int MAX_DEFAULT_OUTPUT_TOKENS = 3000;

    /** Pre-MAX signature (FREE and PRO only); MAX gets its provisional defaults. */
    public CoachPlans(
            String model, String thinkingLevel,
            int freeDaily, int freeHistory, int freeTokens,
            int premiumDaily, int premiumHistory, int premiumTokens,
            String premiumModel, String premiumThinking
    ) {
        this(model, thinkingLevel, freeDaily, freeHistory, freeTokens, premiumDaily, premiumHistory, premiumTokens,
                premiumModel, premiumThinking, MAX_DEFAULT_DAILY, MAX_DEFAULT_HISTORY, MAX_DEFAULT_OUTPUT_TOKENS, "", "");
    }

    @Autowired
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
            @Value("${coach.premium.thinking-level:}") String premiumThinking,

            @Value("${coach.max.daily-messages:" + MAX_DEFAULT_DAILY + "}") int maxDaily,
            @Value("${coach.max.history-turns:" + MAX_DEFAULT_HISTORY + "}") int maxHistory,
            @Value("${coach.max.max-output-tokens:" + MAX_DEFAULT_OUTPUT_TOKENS + "}") int maxTokens,
            @Value("${coach.max.model:}") String maxModel,
            @Value("${coach.max.thinking-level:}") String maxThinking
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

        // MAX falls back to the PRO model/thinking unless it has its own.
        this.max = new PlanLimits("MAX",
                atLeast1(maxDaily), atLeast1(maxHistory), atLeast1(maxTokens),
                orDefault(maxModel, premium.model()),
                clean(maxThinking).isEmpty() ? premium.thinkingLevel() : clean(maxThinking));

        // A typo in an environment variable could silently make MAX worse than PRO.
        if (max.dailyMessages() <= premium.dailyMessages()
                || max.historyTurns() < premium.historyTurns()
                || max.maxOutputTokens() < premium.maxOutputTokens()) {
            log.warn("MAX is not better than PRO (messages/day {} vs {}, history turns {} vs {}, max output tokens {} vs {}). "
                            + "Check the COACH_MAX_* and COACH_PRO_* settings.",
                    max.dailyMessages(), premium.dailyMessages(),
                    max.historyTurns(), premium.historyTurns(),
                    max.maxOutputTokens(), premium.maxOutputTokens());
        }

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
        if (plan == null) return free;
        return switch (plan) {
            case MAX -> max;
            case PRO -> premium;
            case FREE -> free;
        };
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
