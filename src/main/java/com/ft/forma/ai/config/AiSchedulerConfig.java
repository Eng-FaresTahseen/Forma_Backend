package com.ft.forma.ai.config;

import com.ft.forma.ai.AiGateway;
import com.ft.forma.ai.AiRouter;
import com.ft.forma.ai.scheduler.AiSchedulerSettings;
import com.ft.forma.ai.scheduler.PostgresTicketStore;
import com.ft.forma.ai.scheduler.ScheduledAiGateway;
import com.ft.forma.ai.scheduler.TicketStore;
import com.ft.forma.repository.common.AiJobRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.UUID;

/**
 * Wires the shared AI scheduler (Milestone 2C-1). The {@link AiGateway} that feature services inject
 * is the scheduled one (@Primary); the plain {@link AiRouter} bean stays available to the gateway only.
 * Settings: application.properties prefix ai.scheduler.* (environment names in .env.example).
 */
@Configuration
public class AiSchedulerConfig {

    @Bean
    public AiSchedulerSettings aiSchedulerSettings(
            @Value("${ai.scheduler.enabled:true}") boolean enabled,
            @Value("${ai.scheduler.max-concurrent:4}") int maxConcurrent,
            @Value("${ai.scheduler.max-queue-depth:40}") int maxQueueDepth,
            @Value("${ai.scheduler.max-free-queue-depth:30}") int maxFreeQueueDepth,
            @Value("${ai.scheduler.max-active-per-user:3}") int maxActivePerUser,
            @Value("${ai.scheduler.max-wait-seconds:20}") long maxWaitSeconds,
            @Value("${ai.scheduler.summary-max-wait-seconds:5}") long summaryMaxWaitSeconds,
            @Value("${ai.scheduler.poll-interval-millis:400}") long pollMillis,
            @Value("${ai.scheduler.grant-lease-seconds:10}") long grantLeaseSeconds,
            @Value("${ai.scheduler.execution-lease-seconds:75}") long executionLeaseSeconds,
            @Value("${ai.scheduler.premium-head-start-seconds:15}") int premiumHeadStartSeconds,
            @Value("${ai.scheduler.retention-hours:24}") long retentionHours,
            @Value("${ai.total-budget-seconds:55}") long routerBudgetSeconds
    ) {
        return AiSchedulerSettings.normalized(enabled, maxConcurrent, maxQueueDepth, maxFreeQueueDepth,
                maxActivePerUser, maxWaitSeconds, summaryMaxWaitSeconds, pollMillis, grantLeaseSeconds,
                executionLeaseSeconds, routerBudgetSeconds, premiumHeadStartSeconds, retentionHours);
    }

    @Bean
    public TicketStore aiTicketStore(AiJobRepository repository, PlatformTransactionManager txManager,
                                     AiSchedulerSettings settings) {
        return new PostgresTicketStore(repository, txManager, settings);
    }

    /** 3C-2E: no longer @Primary; the quota-enforcing gateway (AiQuotaConfig) wraps it and is the @Primary AiGateway. */
    @Bean
    public AiGateway scheduledAiGateway(AiRouter router, TicketStore store, AiSchedulerSettings settings) {
        // A random id per process: tickets are only ever executed by the process that created them.
        return new ScheduledAiGateway(router, store, settings, UUID.randomUUID().toString(),
                Clock.systemUTC(), Thread::sleep);
    }
}
