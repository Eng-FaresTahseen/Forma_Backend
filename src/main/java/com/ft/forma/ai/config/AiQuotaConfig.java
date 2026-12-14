package com.ft.forma.ai.config;

import com.ft.forma.ai.AiGateway;
import com.ft.forma.ai.AiRouter;
import com.ft.forma.ai.cost.PricingCatalogue;
import com.ft.forma.ai.quota.QuotaEnforcingAiGateway;
import com.ft.forma.ai.spend.SpendEstimator;
import com.ft.forma.ai.spend.SpendSettings;
import com.ft.forma.repository.common.AiUsageEventRepository;
import com.ft.forma.service.AiQuotaReservationService;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.time.Clock;

/** 3C-2E: the {@code @Primary} AiGateway = quota enforcement wrapped around the scheduled gateway (-> router -> providers). */
@Configuration
public class AiQuotaConfig {

    @Bean
    @Primary
    public AiGateway quotaEnforcingAiGateway(
            @Qualifier("scheduledAiGateway") AiGateway scheduled,
            AiRouter router,
            PricingCatalogue catalogue,
            SpendSettings spendSettings,
            AiQuotaReservationService quota,
            AiUsageEventRepository events,
            @Value("${ai.max-candidate-attempts:3}") int maxCandidates,
            @Value("${ai.quota.reserve-safety-factor:1.25}") double safetyFactor
    ) {
        return new QuotaEnforcingAiGateway(scheduled, router, new SpendEstimator(catalogue, spendSettings), quota, events,
                maxCandidates, safetyFactor, Clock.systemUTC());
    }
}
