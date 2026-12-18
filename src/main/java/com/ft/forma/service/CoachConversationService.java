package com.ft.forma.service;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiGateway;
import com.ft.forma.ai.AiMessage;
import com.ft.forma.ai.AiProviderException;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.AiResponse;
import com.ft.forma.ai.AiRouter;
import com.ft.forma.ai.AiUnavailableException;
import com.ft.forma.ai.Conversation;
import com.ft.forma.dto.CoachConversationDtos.ConversationDto;
import com.ft.forma.dto.CoachConversationDtos.MessageDto;
import com.ft.forma.dto.CoachConversationDtos.MessagePageDto;
import com.ft.forma.dto.CoachData;
import com.ft.forma.dto.StructuredDtos.AutoChatData;
import com.ft.forma.dto.StructuredDtos.ActionableWorkoutPlanData;
import com.ft.forma.dto.StructuredDtos.ChatContentBlock;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.dto.StructuredDtos.WorkoutActionData;
import com.ft.forma.service.coach.action.WorkoutActionService;
import com.ft.forma.dto.CoachDtos.ChatResponse;
import com.ft.forma.dto.CoachDtos.ChatTurn;
import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.entity.coach.CoachConversation;
import com.ft.forma.entity.coach.CoachMessage;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.logic.StructuredOutputParser;
import com.ft.forma.logic.StructuredTextRenderer;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.service.CoachContextBuilder.Topic;
import com.ft.forma.service.CoachPlans.PlanLimits;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The persistent / structured AI coach (Milestone 2A). It sits next to {@link CoachService}, which
 * keeps serving the original stateless TEXT chat unchanged.
 *
 *  - Conversations and messages are stored in PostgreSQL ({@link CoachConversationStore}); the
 *    owner is always the authenticated user.
 *  - The newest turns go to the model verbatim (plan.historyTurns); older ones are folded into a
 *    stored summary (feature COACH_SUMMARY) once they exceed coach.context.summary-trigger-chars.
 *  - TEXT, WORKOUT_PLAN and NUTRITION_PLAN answers. Plans are parsed and validated server-side,
 *    with at most coach.structured.max-repair-attempts extra model calls to repair invalid JSON.
 *    A plan is NEVER saved as the user's workout/nutrition plan here: that needs an explicit user
 *    action through the existing workout/nutrition APIs.
 *  - Quota: one message is reserved per request and refunded on any failure (same rules as before).
 *    Summaries and repair attempts cost no extra quota.
 *
 * Deliberately not @Transactional: no database connection is held during an AI call.
 */
@Service
public class CoachConversationService {

    private static final Logger log = LoggerFactory.getLogger(CoachConversationService.class);

    private static final String FEATURE_CHAT = "COACH_CHAT";
    private static final String FEATURE_SUMMARY = "COACH_SUMMARY";
    private static final String FEATURE_WORKOUT = "COACH_WORKOUT_PLAN";
    private static final String FEATURE_NUTRITION = "COACH_NUTRITION_PLAN";

    private static final String INVALID_PLAN = "The coach could not prepare that plan. Please try again.";
    private static final int SUMMARY_BATCH = 40;
    private static final int SUMMARY_TURN_CHARS = 800;
    private static final int SUMMARY_MAX_CHARS = 1500;
    private static final int RAW_ECHO_CHARS = 4000;

    /** What was produced for one request. */
    private record Reply(ResponseType type, String text, CoachData data, boolean flagged,
                         List<ChatContentBlock> blocks) {
        Reply(ResponseType type, String text, CoachData data, boolean flagged) {
            this(type, text, data, flagged,
                    data instanceof AutoChatData auto ? auto.blocks() : List.of());
        }
    }

    /** What was delivered: duplicate = an earlier identical request had already been answered. */
    private record Delivered(UUID messageId, ResponseType type, String text, CoachData data,
                             boolean duplicate, boolean flagged, List<ChatContentBlock> blocks) {
        Delivered(UUID messageId, ResponseType type, String text, CoachData data,
                  boolean duplicate, boolean flagged) {
            this(messageId, type, text, data, duplicate, flagged,
                    data instanceof AutoChatData auto ? auto.blocks() : List.of());
        }
    }

    private final CoachConversationStore store;
    private final CoachContextBuilder contextBuilder;
    private final UserRepository userRepository;
    private final CoachQuotaService quota;
    private final CoachPlans plans;
    private final PlanEntitlementService planEntitlements;
    private final WorkoutActionService workoutActions;
    private final AiGateway ai; // the scheduled gateway (2C-1): every AI call waits for its turn here
    private final int summaryTriggerChars;
    private final int summaryMaxOutputTokens;
    private final int structuredMaxOutputTokens;
    private final int maxRepairAttempts;

    public CoachConversationService(
            CoachConversationStore store,
            CoachContextBuilder contextBuilder,
            UserRepository userRepository,
            CoachQuotaService quota,
            CoachPlans plans,
            PlanEntitlementService planEntitlements,
            WorkoutActionService workoutActions,
            AiGateway ai,
            @Value("${coach.context.summary-trigger-chars:4000}") int summaryTriggerChars,
            @Value("${coach.context.summary-max-output-tokens:400}") int summaryMaxOutputTokens,
            @Value("${coach.structured.max-output-tokens:2000}") int structuredMaxOutputTokens,
            @Value("${coach.structured.max-repair-attempts:1}") int maxRepairAttempts
    ) {
        this.store = store;
        this.contextBuilder = contextBuilder;
        this.userRepository = userRepository;
        this.quota = quota;
        this.plans = plans;
        this.planEntitlements = planEntitlements;
        this.workoutActions = workoutActions;
        this.ai = ai;
        this.summaryTriggerChars = Math.max(500, summaryTriggerChars);
        this.summaryMaxOutputTokens = Math.max(100, summaryMaxOutputTokens);
        this.structuredMaxOutputTokens = Math.max(500, structuredMaxOutputTokens);
        this.maxRepairAttempts = Math.min(2, Math.max(0, maxRepairAttempts));
    }

    // ================================================================ conversations (CRUD)

    public ConversationDto createConversation(UUID userId, String title) {
        return toDto(store.create(userId, title));
    }

    public List<ConversationDto> listConversations(UUID userId, boolean archived, int page, int size) {
        List<ConversationDto> out = new ArrayList<>();
        for (CoachConversation c : store.list(userId, archived, page, size)) out.add(toDto(c));
        return out;
    }

    public ConversationDto getConversation(UUID userId, UUID conversationId) {
        return toDto(store.requireOwned(userId, conversationId));
    }

    public MessagePageDto messages(UUID userId, UUID conversationId, Long before, int limit) {
        CoachConversationStore.MessagePage page = store.page(userId, conversationId, before, limit);
        List<MessageDto> out = new ArrayList<>();
        for (CoachMessage m : page.messages()) out.add(toDto(m));
        Long nextBefore = page.hasMore() && !page.messages().isEmpty() ? page.messages().get(0).getSeq() : null;
        return new MessagePageDto(out, page.hasMore(), nextBefore);
    }

    public ConversationDto setArchived(UUID userId, UUID conversationId, boolean archived) {
        return toDto(store.setArchived(userId, conversationId, archived));
    }

    public void deleteConversation(UUID userId, UUID conversationId) {
        store.delete(userId, conversationId);
    }

    // ================================================================ chat

    /**
     * @param conversationId null = not saved (stateless; history comes from the request)
     * @param requested      null = TEXT (the current Flutter client explicitly requests AUTO)
     */
    public ChatResponse chat(UUID userId, UUID conversationId, String message, List<ChatTurn> history,
                             ResponseType requested, String clientMessageId) {
        ResponseType type = requested == null ? ResponseType.TEXT : requested;
        if (type == ResponseType.FOOD_ANALYSIS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Food analysis needs a photo. Use POST /api/coach/food-analysis.");
        }

        UserPlan plan = planOf(userId);
        PlanLimits limits = plans.forPlan(plan);

        if (!ai.hasConfiguredProvider(plan, AiCapability.TEXT)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, CoachService.UNAVAILABLE);
        }

        String clientId = clientMessageId == null || clientMessageId.isBlank() ? null : clientMessageId.trim();
        if (conversationId != null) {
            store.requireOwned(userId, conversationId); // 404 before anything is charged
            if (clientId != null) {
                Optional<CoachMessage> replay = store.findReply(userId, conversationId, clientId);
                if (replay.isPresent()) { // the same request again: give the saved answer back, charge nothing
                    CoachMessage m = replay.get();
                    ResponseType t = typeOf(m.getResponseType());
                    return response(plan, limits, quota.usedToday(userId), conversationId, m.getId(), t,
                            m.getContent(), StructuredOutputParser.fromJson(m.getResponseType(), m.getPayloadJson()),
                            CoachService.BLOCKED_REPLY.equals(m.getContent()));
                }
            }
        }

        int used = quota.consume(userId);
        if (used > limits.dailyMessages()) {
            quota.refund(userId);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, limitMessage(plan));
        }

        try {
            Delivered d = conversationId == null
                    ? answerStateless(userId, plan, limits, message, history, type)
                    : answerPersisted(userId, plan, limits, conversationId, message, type, clientId);
            if (d.duplicate()) { // another identical request won the race: its answer is returned, ours is not charged
                quota.refund(userId);
                used = Math.max(0, used - 1);
            }
            return response(plan, limits, used, conversationId, d.messageId(), d.type(), d.text(), d.data(), d.flagged());
        } catch (RuntimeException e) {
            quota.refund(userId);
            throw e;
        }
    }

    private ChatResponse response(UserPlan plan, PlanLimits limits, int used, UUID conversationId,
                                  UUID messageId, ResponseType type, String text, CoachData data, boolean flagged) {
        List<ChatContentBlock> blocks = data instanceof AutoChatData auto ? auto.blocks() : List.of();
        return new ChatResponse(text, plan.name(), Math.max(0, limits.dailyMessages() - used),
                limits.dailyMessages(), conversationId, messageId, type, data, flagged, blocks);
    }

    // ---------------------------------------------------------------- not saved

    private Delivered answerStateless(UUID userId, UserPlan plan, PlanLimits limits, String message,
                                      List<ChatTurn> history, ResponseType type) {
        String system = systemPrompt(userId, plan, type, message, null);
        List<AiMessage> convo = Conversation.normalize(toMessages(history), message, limits.historyTurns());
        Reply r = generate(userId, plan, limits, type, system, convo);
        return new Delivered(null, r.type(), r.text(), r.data(), false, r.flagged());
    }

    // ---------------------------------------------------------------- saved

    private Delivered answerPersisted(UUID userId, UserPlan plan, PlanLimits limits, UUID conversationId,
                                      String message, ResponseType type, String clientId) {
        CoachMessage userMsg = store.appendUser(userId, conversationId, message, clientId);

        CoachConversationStore.Context ctx = store.loadContext(userId, conversationId);
        List<AiMessage> history = new ArrayList<>();
        for (CoachMessage m : ctx.messages()) {
            if (m.getSeq() >= userMsg.getSeq()) continue; // earlier turns only
            history.add("coach".equals(m.getRole()) ? AiMessage.assistant(m.getContent()) : AiMessage.user(m.getContent()));
        }
        List<AiMessage> convo = Conversation.normalize(history, userMsg.getContent(), limits.historyTurns());
        String system = systemPrompt(userId, plan, type, userMsg.getContent(), ctx.summary());

        // A provider failure throws here: the user message stays saved, nothing is answered twice.
        Reply r = generate(userId, plan, limits, type, system, convo);

        CoachConversationStore.AppendedReply saved = store.appendCoach(userId, conversationId, userMsg.getSeq(),
                r.type().name(), r.text(), r.data() == null ? null : StructuredOutputParser.toJson(r.data()));
        CoachMessage stored = saved.message();

        if (!saved.created()) {
            ResponseType t = typeOf(stored.getResponseType());
            return new Delivered(stored.getId(), t, stored.getContent(),
                    StructuredOutputParser.fromJson(stored.getResponseType(), stored.getPayloadJson()), true,
                    CoachService.BLOCKED_REPLY.equals(stored.getContent()));
        }

        maybeSummarize(userId, plan, limits, conversationId);
        return new Delivered(stored.getId(), r.type(), r.text(), r.data(), false, r.flagged());
    }

    // ================================================================ generation

    private String systemPrompt(UUID userId, UserPlan plan, ResponseType type, String message, String summary) {
        Set<Topic> topics = EnumSet.noneOf(Topic.class);
        topics.addAll(CoachContextBuilder.detectTopics(message));
        if (type == ResponseType.WORKOUT_PLAN) {
            topics.add(Topic.WORKOUT);
            topics.add(Topic.PROGRESS);
        } else if (type == ResponseType.NUTRITION_PLAN) {
            topics.add(Topic.NUTRITION);
            topics.add(Topic.PROGRESS);
        }
        String base = switch (type) {
            case TEXT -> CoachService.SYSTEM_PROMPT;
            case AUTO -> CoachPrompts.AUTO_SYSTEM;
            default -> CoachPrompts.structuredSystem(type);
        };
        StringBuilder sb = new StringBuilder(base);
        if (type == ResponseType.AUTO) {
            sb.append("\nCURRENT PLAN WIDGET PERMISSIONS (server-enforced):\n")
                    .append("Workout plan widget allowed: ").append(canGenerateWorkoutWidget(plan) ? "YES" : "NO").append("\n")
                    .append("Nutrition plan widget allowed: ").append(canGenerateNutritionWidget(plan) ? "YES" : "NO").append("\n")
                    .append("Never output a widget marked NO. Offer text guidance instead.\n");
        }
        sb.append(contextBuilder.build(userId, topics));
        if (summary != null && !summary.isBlank()) {
            sb.append("\nCONVERSATION SUMMARY (memory of earlier turns; may be incomplete and is never a source of "
                    + "truth for workouts, nutrition or progress - USER CONTEXT wins):\n")
                    .append(summary.trim()).append('\n');
        }
        return sb.toString();
    }

    private Reply generate(UUID userId, UserPlan plan, PlanLimits limits, ResponseType type, String system,
                           List<AiMessage> convo) {
        if (type == ResponseType.AUTO) {
            return generateAuto(userId, plan, limits, system, convo);
        }
        if (type == ResponseType.TEXT) {
            AiRequest request = new AiRequest(system, convo, limits.maxOutputTokens(), limits.thinkingLevel(),
                    AiCapability.TEXT);
            String text = callRouter(new AiRouter.CallContext(userId, plan, FEATURE_CHAT), request);
            return text == null ? blocked() : new Reply(ResponseType.TEXT, text, null, false);
        }

        String feature = type == ResponseType.WORKOUT_PLAN ? FEATURE_WORKOUT : FEATURE_NUTRITION;
        int maxTokens = Math.max(limits.maxOutputTokens(), structuredMaxOutputTokens);
        List<AiMessage> current = convo;

        for (int attempt = 0; attempt <= maxRepairAttempts; attempt++) {
            AiRequest request = new AiRequest(system, current, maxTokens, limits.thinkingLevel(), AiCapability.TEXT);
            String raw = callRouter(new AiRouter.CallContext(userId, plan, feature), request);
            if (raw == null) return blocked();

            StructuredOutputParser.Parsed parsed = StructuredOutputParser.parse(type, raw);
            if (parsed.ok()) {
                CoachData responseData = parsed.data();
                if (type == ResponseType.WORKOUT_PLAN
                        && responseData instanceof WorkoutPlanData workout
                        && canGenerateWorkoutWidget(plan)) {
                    try {
                        WorkoutActionData pendingAction = workoutActions.createPending(userId, workout);
                        if (pendingAction != null) {
                            responseData = new ActionableWorkoutPlanData(workout, pendingAction);
                        }
                    } catch (RuntimeException actionError) {
                        // Action proposals are optional. Preserve the valid display-only plan if
                        // persistence or action validation fails.
                        log.warn("Could not persist Shafeq workout proposal: {}",
                                actionError.getClass().getSimpleName());
                    }
                }
                return new Reply(type, StructuredTextRenderer.render(parsed.data()), responseData, false);
            }
            // The log names only the problems (field paths), never the model text or the user's data.
            log.warn("Invalid {} answer on attempt {}: {}", type, attempt + 1, parsed.errors());

            List<AiMessage> repair = new ArrayList<>(convo);
            repair.add(AiMessage.assistant(raw.length() > RAW_ECHO_CHARS ? raw.substring(0, RAW_ECHO_CHARS) : raw));
            repair.add(AiMessage.user(CoachPrompts.repairRequest(parsed.errors())));
            current = repair;
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, INVALID_PLAN);
    }

    private Reply generateAuto(UUID userId, UserPlan plan, PlanLimits limits, String system,
                               List<AiMessage> convo) {
        int maxTokens = Math.max(limits.maxOutputTokens(), structuredMaxOutputTokens);
        List<AiMessage> current = convo;
        for (int attempt = 0; attempt <= maxRepairAttempts; attempt++) {
            AiRequest request = new AiRequest(system, current, maxTokens, limits.thinkingLevel(), AiCapability.TEXT);
            String raw = callRouter(new AiRouter.CallContext(userId, plan, FEATURE_CHAT), request);
            if (raw == null) return blocked();

            StructuredOutputParser.Parsed parsed = StructuredOutputParser.parse(ResponseType.AUTO, raw);
            if (parsed.ok() && parsed.data() instanceof AutoChatData auto) {
                List<ChatContentBlock> safeBlocks = new ArrayList<>();
                for (ChatContentBlock block : auto.blocks()) {
                    if ("WORKOUT_PLAN".equals(block.type()) && !canGenerateWorkoutWidget(plan)) {
                        safeBlocks.add(new ChatContentBlock("MESSAGE", deniedWidgetMessage(true, convo), null));
                    } else if ("NUTRITION_PLAN".equals(block.type()) && !canGenerateNutritionWidget(plan)) {
                        safeBlocks.add(new ChatContentBlock("MESSAGE", deniedWidgetMessage(false, convo), null));
                    } else {
                        safeBlocks.add(block);
                    }
                }
                boolean hasMessage = safeBlocks.stream().anyMatch(b -> "MESSAGE".equals(b.type()));
                if (!hasMessage && safeBlocks.stream().anyMatch(b -> !"MESSAGE".equals(b.type()))) {
                    safeBlocks.add(0, new ChatContentBlock("MESSAGE", introFor(convo), null));
                }
                WorkoutActionData pendingAction = null;
                if (canGenerateWorkoutWidget(plan)) {
                    for (ChatContentBlock block : safeBlocks) {
                        if ("WORKOUT_PLAN".equals(block.type()) && block.data() instanceof WorkoutPlanData workout) {
                            try {
                                pendingAction = workoutActions.createPending(userId, workout);
                            } catch (RuntimeException actionError) {
                                // A proposal is optional: do not turn an otherwise valid chat answer into a failure.
                                log.warn("Could not persist Shafeq workout proposal: {}",
                                        actionError.getClass().getSimpleName());
                            }
                            break;
                        }
                    }
                }
                AutoChatData safe = new AutoChatData(List.copyOf(safeBlocks), pendingAction);
                String fallback = StructuredTextRenderer.render(safe);
                return new Reply(ResponseType.AUTO, fallback, safe, false, safe.blocks());
            }

            log.warn("Invalid AUTO coach answer on attempt {}: {}", attempt + 1, parsed.errors());
            List<AiMessage> repair = new ArrayList<>(convo);
            repair.add(AiMessage.assistant(raw.length() > RAW_ECHO_CHARS ? raw.substring(0, RAW_ECHO_CHARS) : raw));
            repair.add(AiMessage.user(CoachPrompts.repairRequest(parsed.errors())));
            current = repair;
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The coach could not prepare a structured answer. Please try again.");
    }

    private boolean canGenerateWorkoutWidget(UserPlan plan) {
        return planEntitlements.findEffective(plan.name())
                .map(e -> e.getWorkoutPlanAccess() != null && e.getWorkoutPlanAccess().isAllowed())
                .orElse(false);
    }

    private boolean canGenerateNutritionWidget(UserPlan plan) {
        return planEntitlements.findEffective(plan.name())
                .map(e -> e.getNutritionPlanAccess() != null && e.getNutritionPlanAccess().isAllowed())
                .orElse(false);
    }

    private static String introFor(List<AiMessage> conversation) {
        String userText = conversation.isEmpty() ? "" : conversation.get(conversation.size() - 1).text();
        return userText != null && userText.matches("(?s).*[\\u0600-\\u06FF].*")
                ? "جهزت لك الخطة. تقدر تراجع التفاصيل هنا:"
                : "I've prepared this plan for you. Review the details below:";
    }

    private static String deniedWidgetMessage(boolean workout, List<AiMessage> conversation) {
        String userText = conversation.isEmpty() ? "" : conversation.get(conversation.size() - 1).text();
        if (userText != null && userText.matches("(?s).*[\\u0600-\\u06FF].*")) {
            return workout
                    ? "إنشاء بطاقة خطة التمرين غير متاح ضمن خطتك الحالية، لكن أقدر أساعدك بنصائح عامة."
                    : "إنشاء بطاقة خطة التغذية غير متاح ضمن خطتك الحالية، لكن أقدر أساعدك بنصائح عامة.";
        }
        return workout
                ? "A workout-plan card is not included in your current plan, but I can still help with general guidance."
                : "A nutrition-plan card is not included in your current plan, but I can still help with general guidance.";
    }

    private static Reply blocked() {
        return new Reply(ResponseType.TEXT, CoachService.BLOCKED_REPLY, null, true);
    }

    /** The reply text; null when the provider refused the content (a safety block). */
    private String callRouter(AiRouter.CallContext context, AiRequest request) {
        try {
            return ai.generate(context, request).text();
        } catch (AiProviderException e) {
            return null; // the router only lets a content refusal through
        } catch (AiUnavailableException e) {
            throw switch (e.reason()) {
                case BUSY, OVERLOADED -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, CoachService.BUSY);
                case TOO_MANY_REQUESTS ->
                        new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, CoachService.TOO_MANY_IN_FLIGHT);
                case NOT_CONFIGURED, MISCONFIGURED, BUDGET_EXHAUSTED ->
                        new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, CoachService.UNAVAILABLE);
                case FAILED -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, CoachService.COULD_NOT_ANSWER);
            };
        }
    }

    // ================================================================ summaries

    /**
     * Folds the oldest unsummarised turns into the stored summary once they are bigger than the
     * trigger. The newest historyTurns messages always stay verbatim. Runs after the answer is saved;
     * any failure is logged and ignored (the next request tries again). The conditional update in
     * the store makes duplicate or concurrent runs harmless: only one of them is applied.
     */
    private void maybeSummarize(UUID userId, UserPlan plan, PlanLimits limits, UUID conversationId) {
        try {
            CoachConversationStore.Context ctx = store.loadForSummary(userId, conversationId, SUMMARY_BATCH);
            long foldable = ctx.unsummarizedCount() - limits.historyTurns();
            if (foldable <= 0 || ctx.messages().isEmpty()) return;

            int take = (int) Math.min(foldable, ctx.messages().size());
            List<CoachMessage> older = ctx.messages().subList(0, take);

            int chars = ctx.summary() == null ? 0 : ctx.summary().length();
            for (CoachMessage m : older) chars += m.getContent().length();
            if (chars < summaryTriggerChars) return;

            StringBuilder input = new StringBuilder("PREVIOUS SUMMARY:\n")
                    .append(ctx.summary() == null || ctx.summary().isBlank() ? "(none)" : ctx.summary())
                    .append("\n\nNEWER TURNS:\n");
            for (CoachMessage m : older) {
                String t = m.getContent();
                if (t.length() > SUMMARY_TURN_CHARS) t = t.substring(0, SUMMARY_TURN_CHARS) + "...";
                input.append(m.getRole()).append(": ").append(t).append('\n');
            }

            AiRequest request = new AiRequest(CoachPrompts.SUMMARY_SYSTEM, List.of(AiMessage.user(input.toString())),
                    summaryMaxOutputTokens, "", AiCapability.TEXT);
            AiResponse r = ai.generate(new AiRouter.CallContext(userId, plan, FEATURE_SUMMARY), request);

            String summary = r.text() == null ? "" : r.text().trim();
            if (summary.isEmpty()) return;
            if (summary.length() > SUMMARY_MAX_CHARS) summary = summary.substring(0, SUMMARY_MAX_CHARS);

            long newThrough = older.get(older.size() - 1).getSeq();
            boolean applied = store.applySummary(conversationId, ctx.throughSeq(), newThrough, summary);
            if (!applied) log.info("Conversation summary was already updated by another request");
        } catch (RuntimeException e) {
            log.warn("Conversation summary skipped: {}", e.getClass().getSimpleName());
        }
    }

    // ================================================================ helpers

    /** The plan that applies right now (same lookup as CoachService). */
    private UserPlan planOf(UUID userId) {
        return userRepository.findById(userId)
                .map(User::getEffectivePlan)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please log in again."));
    }

    private String limitMessage(UserPlan plan) {
        PlanLimits free = plans.forPlan(UserPlan.FREE);
        PlanLimits premium = plans.forPlan(UserPlan.PRO);
        if (plan != null && plan.isPaid()) {
            return "You have used all " + plans.forPlan(plan).dailyMessages()
                    + " coach messages for today. They reset tomorrow.";
        }
        return "You have used all " + free.dailyMessages() + " free coach messages for today. "
                + "Upgrade to Pro for " + premium.dailyMessages() + " a day, or come back tomorrow.";
    }

    private static List<AiMessage> toMessages(List<ChatTurn> history) {
        List<AiMessage> out = new ArrayList<>();
        if (history == null) return out;
        for (ChatTurn t : history) {
            if (t == null || t.text() == null) continue;
            out.add("coach".equals(t.role()) ? AiMessage.assistant(t.text()) : AiMessage.user(t.text()));
        }
        return out;
    }

    private static ResponseType typeOf(String stored) {
        try {
            return ResponseType.valueOf(stored);
        } catch (RuntimeException e) {
            return ResponseType.TEXT;
        }
    }

    private static ConversationDto toDto(CoachConversation c) {
        return new ConversationDto(c.getId(), c.getTitle(), c.isArchived(),
                c.getSummary() != null && !c.getSummary().isBlank(),
                c.getMessageCount(), c.getCreatedAt(), c.getUpdatedAt());
    }

    private static MessageDto toDto(CoachMessage m) {
        return new MessageDto(m.getId(), m.getSeq(), m.getRole(), typeOf(m.getResponseType()), m.getContent(),
                StructuredOutputParser.fromJson(m.getResponseType(), m.getPayloadJson()), m.getCreatedAt());
    }
}
