package com.ft.forma.service;

import com.ft.forma.dto.AdminAnalyticsDtos.*;
import com.ft.forma.dto.SubscriptionDtos.AuditView;
import com.ft.forma.entity.identity.PlanCodes;
import com.ft.forma.repository.admin.AdminQueryRepository;
import com.ft.forma.repository.admin.AdminQueryRepository.*;
import com.ft.forma.repository.subscription.SubscriptionAuditRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Dashboard, analytics and user listing for administrators (Milestone 2C-3). Read-only. All numbers come
 * from database-side aggregates over data that is actually persisted; nothing is estimated.
 * Authorization is the /api/admin/** rule in SecurityConfig.
 */
@Service
public class AdminAnalyticsService {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 366;
    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_PAGE = 100_000;
    private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9_.:/\\-]{1,120}");
    private static final Set<String> SORTS = Set.of("createdAt", "name", "email", "subscriptionExpiresAt");

    private final AdminQueryRepository queries;
    private final SubscriptionAuditRepository audits;
    private final Clock clock;

    @Autowired
    public AdminAnalyticsService(AdminQueryRepository queries, SubscriptionAuditRepository audits) {
        this(queries, audits, Clock.systemUTC());
    }

    AdminAnalyticsService(AdminQueryRepository queries, SubscriptionAuditRepository audits, Clock clock) {
        this.queries = queries;
        this.audits = audits;
        this.clock = clock;
    }

    // ---------- date range ----------

    /** Resolved UTC range: from inclusive, to exclusive (the day after the last requested date). */
    record Window(LocalDate fromDate, LocalDate toDate) {
        Instant from() { return fromDate.atStartOfDay().toInstant(ZoneOffset.UTC); }
        Instant toExclusive() { return toDate.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC); }
        int days() { return (int) ChronoUnit.DAYS.between(fromDate, toDate) + 1; }
        Range echo() { return new Range(fromDate.toString(), toDate.toString(), days()); }
    }

    /** from/to are inclusive UTC dates. Defaults: the last {@code defaultDays} days ending today. */
    Window window(LocalDate from, LocalDate to, int defaultDays, int maxDays) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        LocalDate end = to != null ? to : today;
        LocalDate start = from != null ? from : end.minusDays(defaultDays - 1L);
        if (start.isAfter(end)) throw bad("from must not be after to.");
        if (end.isAfter(today)) throw bad("to must not be in the future.");
        if (ChronoUnit.DAYS.between(start, end) + 1 > maxDays) throw bad("The date range may span at most " + maxDays + " days.");
        if (start.isBefore(LocalDate.of(2000, 1, 1))) throw bad("from is too far in the past.");
        return new Window(start, end);
    }

    // ---------- dashboard ----------

    @Transactional(readOnly = true)
    public DashboardSummary dashboard(Integer days) {
        int d = days == null ? DEFAULT_DAYS : days;
        if (d < 1 || d > MAX_DAYS) throw bad("days must be between 1 and " + MAX_DAYS + ".");
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        Window w = new Window(today.minusDays(d - 1L), today);
        Instant now = clock.instant();
        AiFilter all = new AiFilter(w.from(), w.toExclusive(), null, null, null, null, null, null, null, null);
        return new DashboardSummary(
                now, w.echo(),
                queries.userCounts(now, w.from(), w.toExclusive()),
                queries.aiCounts(all),
                queries.coachMessages(null, w.fromDate(), w.toDate()),
                queries.foodImageAnalyses(null, w.fromDate(), w.toDate()),
                queries.pendingSubscriptionRequests(),
                List.of(
                        "AI counts are provider ATTEMPTS (ai_usage_event has one row per attempt); one user request that failed over to a second model produces two rows.",
                        "Forma's own request rate limiting (RateLimitFilter) and quota rejections are NOT persisted; only provider-side rate limiting (failure kind RATE_LIMITED) is counted.",
                        "There is no account status (active/suspended) field, so there is no status metric.",
                        "ai_job rows are kept only ~24 h and are not used for analytics.",
                        "coach/image quota rows use usage_date in coach.quota-timezone (default UTC)."));
    }

    // ---------- AI analytics ----------

    @Transactional(readOnly = true)
    public AiAnalytics ai(LocalDate from, LocalDate to, String provider, String model, String plan,
                          String feature, String capability, Boolean success, String failureKind) {
        Window w = window(from, to, DEFAULT_DAYS, MAX_DAYS);
        String planV = planFilter(plan);
        String capV = upperEnum(capability, "capability", Set.of("TEXT", "VISION"));
        AiFilter f = new AiFilter(w.from(), w.toExclusive(), null,
                token(provider, "provider", true), token(model, "model", false), planV,
                token(feature, "feature", true), capV, success, token(failureKind, "failureKind", true));
        return new AiAnalytics(
                w.echo(), new AiFilterEcho(f.provider(), f.model(), f.plan(), f.feature(), f.capability(), f.success(), f.failureKind()),
                queries.aiTotals(f),
                queries.aiGrouped(f, "provider"), queries.aiByModel(f), queries.aiGrouped(f, "plan"),
                queries.aiGrouped(f, "feature"), queries.aiGrouped(f, "capability"), queries.aiGrouped(f, "failure_kind"),
                queries.aiDaily(f),
                List.of("Rows are provider attempts. Tokens/latency are what the router recorded (failed attempts usually have 0 tokens).",
                        "Days are UTC. Breakdowns list at most 100 groups. Prompts, answers and images are never stored."));
    }

    // ---------- registrations ----------

    @Transactional(readOnly = true)
    public RegistrationAnalytics registrations(LocalDate from, LocalDate to, String granularity) {
        String g = granularity == null ? "day" : granularity.trim().toLowerCase(Locale.ROOT);
        int max = switch (g) {
            case "day" -> 366;
            case "week" -> 1830;
            case "month" -> 3660;
            default -> throw bad("granularity must be day, week or month.");
        };
        Window w = window(from, to, DEFAULT_DAYS, max);
        List<RegistrationPoint> points = queries.registrations(g, w.from(), w.toExclusive());
        long total = points.stream().mapToLong(RegistrationPoint::registrations).sum();
        return new RegistrationAnalytics(w.echo(), g, total, points);
    }

    // ---------- users ----------

    @Transactional(readOnly = true)
    public AdminUserPage users(Integer page, Integer size, String q, String plan, String subscription, String role,
                               LocalDate registeredFrom, LocalDate registeredTo, String sort, String dir) {
        int p = page == null ? 0 : page;
        int s = size == null ? 20 : size;
        if (p < 0 || p > MAX_PAGE) throw bad("page must be between 0 and " + MAX_PAGE + ".");
        if (s < 1 || s > MAX_PAGE_SIZE) throw bad("size must be between 1 and " + MAX_PAGE_SIZE + ".");
        String sortKey = sort == null || sort.isBlank() ? "createdAt" : sort.trim();
        if (!SORTS.contains(sortKey)) throw bad("sort must be one of " + new TreeSet<>(SORTS) + ".");
        boolean asc;
        if (dir == null || dir.isBlank() || dir.equalsIgnoreCase("desc")) asc = false;
        else if (dir.equalsIgnoreCase("asc")) asc = true;
        else throw bad("dir must be asc or desc.");
        String query = null;
        if (q != null && !q.isBlank()) {
            query = q.trim();
            if (query.length() > 100) throw bad("q must be at most 100 characters.");
        }
        if (registeredFrom != null && registeredTo != null && registeredFrom.isAfter(registeredTo)) {
            throw bad("registeredFrom must not be after registeredTo.");
        }
        UserFilter f = new UserFilter(query,
                planFilter(plan),
                upperEnum(subscription, "subscription", Set.of("ACTIVE", "EXPIRED", "NONE")),
                upperEnum(role, "role", Set.of("USER", "ADMIN")),
                registeredFrom == null ? null : registeredFrom.atStartOfDay().toInstant(ZoneOffset.UTC),
                registeredTo == null ? null : registeredTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        Instant now = clock.instant();
        UserPageResult r = queries.users(f, now, sortKey, asc, p, s);
        List<AdminUserSummary> items = r.rows().stream().map(u -> summary(u, now)).toList();
        int pages = (int) Math.min(Integer.MAX_VALUE, (r.total() + s - 1) / s);
        return new AdminUserPage(items, p, s, r.total(), pages, sortKey, asc ? "asc" : "desc");
    }

    @Transactional(readOnly = true)
    public AdminUserDetail userDetail(UUID userId) {
        UserRow u = queries.user(userId).orElseThrow(SubscriptionService::userNotFound);
        List<AuditView> audit = audits.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 10))
                .stream().map(AuditView::from).toList();
        return new AdminUserDetail(summary(u, clock.instant()), audit);
    }

    @Transactional(readOnly = true)
    public UserUsage userUsage(UUID userId, Integer days) {
        queries.user(userId).orElseThrow(SubscriptionService::userNotFound);
        int d = days == null ? DEFAULT_DAYS : days;
        if (d < 1 || d > MAX_DAYS) throw bad("days must be between 1 and " + MAX_DAYS + ".");
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        Window w = new Window(today.minusDays(d - 1L), today);
        AiFilter f = new AiFilter(w.from(), w.toExclusive(), userId, null, null, null, null, null, null, null);
        AiStatRow totals = queries.aiTotals(f);
        return new UserUsage(userId.toString(), w.echo(), queries.aiCounts(f),
                totals.inputTokens(), totals.outputTokens(), totals.avgLatencyMs(),
                queries.aiGrouped(f, "feature"),
                queries.coachMessages(userId, w.fromDate(), w.toDate()),
                queries.foodImageAnalyses(userId, w.fromDate(), w.toDate()),
                List.of("AI counts are provider attempts. Quota totals use usage_date in coach.quota-timezone (default UTC).",
                        "usersWhoUsedIt is 1 or 0 here."));
    }

    // ---------- helpers ----------

    static AdminUserSummary summary(UserRow u, Instant now) {
        String state = SubscriptionService.stateOf(u.subscriptionPlan(), u.subscriptionExpiresAt(), now);
        String plan = "ACTIVE".equals(state) ? PlanCodes.normalize(u.subscriptionPlan()) : "FREE";
        return new AdminUserSummary(u.id().toString(), u.publicId(), u.name(), u.email(),
                u.role() == null ? "USER" : u.role(), plan, state, u.subscriptionExpiresAt(), u.createdAt());
    }

    /** FREE, PRO or MAX; the legacy spelling PREMIUM is still accepted as an alias of PRO. */
    private static String planFilter(String plan) {
        String v = upperEnum(plan, "plan", Set.of("FREE", "PRO", "PREMIUM", "MAX"));
        return PlanCodes.normalize(v);
    }

    private static String upperEnum(String v, String name, Set<String> allowed) {
        if (v == null || v.isBlank()) return null;
        String x = v.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(x)) throw bad(name + " must be one of " + new TreeSet<>(allowed) + ".");
        return x;
    }

    private static String token(String v, String name, boolean upper) {
        if (v == null || v.isBlank()) return null;
        String x = v.trim();
        if (!SAFE_TOKEN.matcher(x).matches()) throw bad(name + " contains unsupported characters.");
        return upper ? x.toUpperCase(Locale.ROOT) : x;
    }

    static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
