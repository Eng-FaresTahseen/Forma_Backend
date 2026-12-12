package com.ft.forma.dto;

import java.time.Instant;
import java.util.List;

/** Admin dashboard / analytics / user-management response shapes (Milestone 2C-3). Aggregates only. */
public final class AdminAnalyticsDtos {
    private AdminAnalyticsDtos() {}

    public record Range(String from, String to, int days) {}

    public record UserCounts(
            long total, long free, long premiumActive, long premiumExpired,
            long premiumWithoutExpiry, long premiumExpiringIn7Days, long admins, long registeredInRange) {}

    /** Rows of ai_usage_event: one per provider ATTEMPT. */
    public record AiCounts(
            long attempts, long successfulAttempts, long failedAttempts,
            long textAttempts, long visionAttempts, long providerRateLimitedAttempts, long distinctUsers) {}

    public record QuotaUsage(long totalUsed, long usersWhoUsedIt) {}

    public record DashboardSummary(
            Instant generatedAt, Range range, UserCounts users, AiCounts ai,
            QuotaUsage coachMessages, QuotaUsage foodImageAnalyses, long pendingSubscriptionRequests,
            List<String> notAvailable) {}

    /** One aggregate row. key2 is only used by the model breakdown (key = provider, key2 = model). */
    public record AiStatRow(
            String key, String key2, long attempts, long successfulAttempts, long failedAttempts,
            long inputTokens, long outputTokens, Double avgLatencyMs, Double avgSuccessLatencyMs) {}

    public record AiAnalytics(
            Range range, AiFilterEcho filters, AiStatRow totals,
            List<AiStatRow> byProvider, List<AiStatRow> byModel, List<AiStatRow> byPlan,
            List<AiStatRow> byFeature, List<AiStatRow> byCapability, List<AiStatRow> byFailureKind,
            List<AiStatRow> daily, List<String> notes) {}

    public record AiFilterEcho(String provider, String model, String plan, String feature,
                               String capability, Boolean success, String failureKind) {}

    public record RegistrationPoint(String bucketStart, long registrations) {}

    public record RegistrationAnalytics(Range range, String granularity, long total, List<RegistrationPoint> points) {}

    public record AdminUserSummary(
            String id, String publicId, String name, String email, String role,
            String plan, String subscriptionState, Instant subscriptionExpiresAt, Instant createdAt) {}

    public record AdminUserPage(List<AdminUserSummary> items, int page, int size,
                                long totalItems, int totalPages, String sort, String dir) {}

    public record AdminUserDetail(AdminUserSummary user, List<SubscriptionDtos.AuditView> recentSubscriptionChanges) {}

    public record UserUsage(
            String userId, Range range, AiCounts ai, long inputTokens, long outputTokens, Double avgLatencyMs,
            List<AiStatRow> aiByFeature, QuotaUsage coachMessages, QuotaUsage foodImageAnalyses, List<String> notes) {}
}
