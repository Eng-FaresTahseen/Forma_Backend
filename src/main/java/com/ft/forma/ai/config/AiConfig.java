package com.ft.forma.ai.config;

import com.ft.forma.ai.*;
import com.ft.forma.ai.spend.SpendGuard;
import com.ft.forma.ai.provider.GeminiProvider;
import com.ft.forma.ai.provider.GroqProvider;
import com.ft.forma.ai.provider.JdkHttpTransport;
import com.ft.forma.ai.provider.OpenRouterProvider;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.logic.ImageValidator;
import com.ft.forma.service.CoachPlans;
import com.ft.forma.service.GeminiKeyPool;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/**
 * Wires the provider layer. All settings come from application.properties / environment
 * variables (see .env.example). Keys: GROQ_API, OPENROUTER_API, GEMINI_API.
 */
@Configuration
public class AiConfig {

    private static final String OPENROUTER_DEFAULT_MODEL = "meta-llama/llama-3.3-70b-instruct:free";

    @Bean
    public HttpTransport aiHttpTransport() {
        return new JdkHttpTransport();
    }

    @Bean
    public AiProvider geminiProvider(
            HttpTransport http,
            GeminiKeyPool pool,
            @Value("${coach.api-url:https://generativelanguage.googleapis.com/v1beta/models}") String apiUrl,
            @Value("${ai.attempt-timeout-seconds:20}") long timeoutSeconds
    ) {
        return new GeminiProvider(http, pool, apiUrl, Duration.ofSeconds(Math.max(1, timeoutSeconds)));
    }

    @Bean
    public AiProvider groqProvider(
            HttpTransport http,
            @Value("${ai.groq.api-key:}") String key,
            @Value("${ai.groq.base-url:https://api.groq.com/openai/v1}") String baseUrl,
            @Value("${ai.attempt-timeout-seconds:20}") long timeoutSeconds
    ) {
        return new GroqProvider(http, key, baseUrl, Duration.ofSeconds(Math.max(1, timeoutSeconds)));
    }

    @Bean
    public AiProvider openRouterProvider(
            HttpTransport http,
            @Value("${ai.openrouter.api-key:}") String key,
            @Value("${ai.openrouter.base-url:https://openrouter.ai/api/v1}") String baseUrl,
            @Value("${ai.openrouter.referer:}") String referer,
            @Value("${ai.openrouter.title:Forma}") String title,
            @Value("${ai.attempt-timeout-seconds:20}") long timeoutSeconds
    ) {
        return new OpenRouterProvider(http, key, baseUrl, Duration.ofSeconds(Math.max(1, timeoutSeconds)),
                referer, title);
    }

    @Bean
    public CapabilityDetector capabilityDetector(@Value("${ai.vision-models:}") String extra) {
        return new CapabilityDetector(new HashSet<>(Arrays.asList(extra.split("[,;\\s]+"))));
    }

    @Bean
    public RoutingTable routingTable(
            CoachPlans plans,
            CapabilityDetector detector,
            @Value("${ai.route.free.text:}") String freeText,
            @Value("${ai.route.premium.text:}") String premiumText,
            @Value("${ai.route.free.vision:}") String freeVision,
            @Value("${ai.route.premium.vision:}") String premiumVision,
            @Value("${ai.route.max.text:}") String maxText,
            @Value("${ai.route.max.vision:}") String maxVision,
            @Value("${ai.groq.free-model:llama-3.1-8b-instant}") String groqFree,
            @Value("${ai.groq.premium-model:llama-3.3-70b-versatile}") String groqPremium,
            @Value("${ai.openrouter.model:" + OPENROUTER_DEFAULT_MODEL + "}") String openRouterModel
    ) {
        // Defaults reuse the coach.model / coach.premium.model the app already has for Gemini.
        String geminiFree = plans.forPlan(UserPlan.FREE).model();
        String geminiPremium = plans.forPlan(UserPlan.PRO).model();
        if (freeText.isBlank()) {
            freeText = "groq:" + groqFree + ",gemini:" + geminiFree + ",openrouter:" + openRouterModel;
        }
        if (premiumText.isBlank()) {
            premiumText = "gemini:" + geminiPremium + ",groq:" + groqPremium + ",openrouter:" + openRouterModel;
        }
        // MAX: blank = the PRO chains (see RoutingTable); set AI_ROUTE_MAX_TEXT / AI_ROUTE_MAX_VISION only to give MAX its own models.
        return new RoutingTable(freeText, premiumText, freeVision, premiumVision, maxText, maxVision, detector);
    }

    @Bean
    public ProviderHealthTracker providerHealthTracker() {
        return new ProviderHealthTracker(Clock.systemUTC());
    }

    @Bean
    public AiRouter aiRouter(
            List<AiProvider> providers,
            RoutingTable table,
            ProviderHealthTracker health,
            JpaAiUsageRecorder recorder,
            SpendGuard spendGuard,
            @Value("${ai.max-candidate-attempts:3}") int maxCandidates,
            @Value("${ai.transient-retries:1}") int transientRetries,
            @Value("${ai.cooldown.rate-limit-seconds:60}") long rateLimitSeconds,
            @Value("${ai.cooldown.auth-seconds:600}") long authSeconds,
            @Value("${ai.cooldown.bad-request-seconds:300}") long badRequestSeconds,
            @Value("${ai.cooldown.transient-seconds:10}") long transientSeconds,
            @Value("${ai.total-budget-seconds:55}") long budgetSeconds
    ) {
        AiRouter.Settings settings = new AiRouter.Settings(
                Math.max(1, maxCandidates),
                Math.max(0, transientRetries),
                Duration.ofSeconds(Math.max(1, rateLimitSeconds)),
                Duration.ofSeconds(Math.max(1, authSeconds)),
                Duration.ofSeconds(Math.max(1, badRequestSeconds)),
                Duration.ofSeconds(Math.max(1, transientSeconds)),
                Duration.ofSeconds(Math.max(5, budgetSeconds)));
        return new AiRouter(providers, table, health, settings, recorder, Clock.systemUTC(), spendGuard);
    }

    /** Validates uploaded food photos (real bytes, size cap). Used by the 2B endpoint (part 2). */
    @Bean
    public ImageValidator imageValidator(@Value("${coach.image.max-bytes:3000000}") int maxBytes) {
        return new ImageValidator(Math.max(1024, maxBytes));
    }
}
