package com.ft.forma.service;

import com.ft.forma.ai.AiCapability;
import com.ft.forma.ai.AiGateway;
import com.ft.forma.ai.AiProviderType;
import com.ft.forma.ai.AiRequest;
import com.ft.forma.ai.AiResponse;
import com.ft.forma.ai.AiRouter;
import com.ft.forma.dto.CoachDtos.ChatResponse;
import com.ft.forma.dto.CoachDtos.ResponseType;
import com.ft.forma.dto.StructuredDtos.ActionableWorkoutPlanData;
import com.ft.forma.dto.StructuredDtos.AutoChatData;
import com.ft.forma.dto.StructuredDtos.WorkoutActionData;
import com.ft.forma.dto.StructuredDtos.WorkoutPlanData;
import com.ft.forma.entity.identity.User;
import com.ft.forma.entity.identity.UserPlan;
import com.ft.forma.entity.subscription.FeatureAccess;
import com.ft.forma.entity.subscription.PlanAiEntitlement;
import com.ft.forma.logic.StructuredOutputParser;
import com.ft.forma.repository.identity.UserRepository;
import com.ft.forma.service.coach.action.WorkoutActionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** End-to-end service-flow contract tests for Shafeq action proposal generation (no HTTP/database/provider). */
class CoachConversationWorkoutActionTest {

    private static final String WORKOUT_JSON = """
            {"title":"Push Day","goal":"Strength","days":[
              {"name":"Monday - Push","dayNumber":2,"focus":"Chest","exercises":[
                {"name":"Barbell Bench Press","sets":3,"reps":"8-12","targetReps":8,"restSeconds":90,"notes":null}
              ]}
            ],"notes":[]}
            """;

    private static final String AUTO_JSON = """
            {"blocks":[
              {"type":"MESSAGE","text":"I've prepared your workout."},
              {"type":"WORKOUT_PLAN","data":%s}
            ]}
            """.formatted(WORKOUT_JSON);

    private static final String TEXT_REPLY = "Keep your training consistent and recover well.";

    private final CoachConversationStore store = mock(CoachConversationStore.class);
    private final CoachContextBuilder context = mock(CoachContextBuilder.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CoachQuotaService quota = mock(CoachQuotaService.class);
    private final PlanEntitlementService entitlements = mock(PlanEntitlementService.class);
    private final WorkoutActionService actions = mock(WorkoutActionService.class);
    private final AiGateway ai = mock(AiGateway.class);
    private final User user = mock(User.class);
    private final PlanAiEntitlement pro = mock(PlanAiEntitlement.class);

    private final UUID userId = UUID.randomUUID();
    private final UUID actionId = UUID.randomUUID();
    private final CoachPlans plans = new CoachPlans(
            "test-model", "", 10, 6, 800, 100, 12, 1500, "", "");

    private CoachConversationService service;

    @BeforeEach
    void setUp() {
        when(users.findById(userId)).thenReturn(Optional.of(user));
        when(user.getEffectivePlan()).thenReturn(UserPlan.PRO);
        when(ai.hasConfiguredProvider(UserPlan.PRO, AiCapability.TEXT)).thenReturn(true);
        when(ai.generate(any(AiRouter.CallContext.class), any(AiRequest.class)))
                .thenAnswer(invocation -> new AiResponse(
                        TEXT_REPLY, AiProviderType.GEMINI, "test-model", 1, 1, 1));
        when(quota.consume(userId)).thenReturn(1);
        when(context.build(eq(userId), anySet())).thenReturn("USER CONTEXT\n");
        when(entitlements.findEffective("PRO")).thenReturn(Optional.of(pro));
        when(pro.getWorkoutPlanAccess()).thenReturn(FeatureAccess.ENABLED);

        service = new CoachConversationService(
                store, context, users, quota, plans, entitlements, actions, ai,
                4000, 400, 2000, 0);
    }

    @Test
    void explicitWorkoutPlanRouteReturnsActionMetadataAlongsideCanonicalPlanFields() {
        when(ai.generate(any(AiRouter.CallContext.class), any(AiRequest.class)))
                .thenReturn(new AiResponse(WORKOUT_JSON, AiProviderType.GEMINI, "test-model", 1, 1, 1));
        when(actions.createPending(eq(userId), any(WorkoutPlanData.class))).thenAnswer(invocation -> {
            WorkoutPlanData payload = invocation.getArgument(1);
            return pendingAction(payload);
        });

        ChatResponse response = service.chat(userId, null, "Create a workout plan",
                null, ResponseType.WORKOUT_PLAN, null);

        assertEquals(ResponseType.WORKOUT_PLAN, response.type());
        assertInstanceOf(ActionableWorkoutPlanData.class, response.data());
        ActionableWorkoutPlanData data = (ActionableWorkoutPlanData) response.data();
        assertEquals("Push Day", data.title());
        assertEquals(actionId, data.action().id());
        assertEquals("PENDING", data.action().status());
        assertEquals(2, data.days().get(0).dayNumber());
        verify(actions).createPending(eq(userId), any(WorkoutPlanData.class));

        String stored = StructuredOutputParser.toJson(data);
        Object restored = StructuredOutputParser.fromJson(ResponseType.WORKOUT_PLAN.name(), stored);
        assertInstanceOf(ActionableWorkoutPlanData.class, restored);
        assertEquals(actionId, ((ActionableWorkoutPlanData) restored).action().id());
    }

    @Test
    void autoRouteReturnsActionMetadataBesideOrderedBlocks() {
        when(ai.generate(any(AiRouter.CallContext.class), any(AiRequest.class)))
                .thenReturn(new AiResponse(AUTO_JSON, AiProviderType.GROQ, "test-model", 1, 1, 1));
        when(actions.createPending(eq(userId), any(WorkoutPlanData.class))).thenAnswer(invocation -> {
            WorkoutPlanData payload = invocation.getArgument(1);
            return pendingAction(payload);
        });

        ChatResponse response = service.chat(userId, null, "Build me a push workout",
                null, ResponseType.AUTO, null);

        assertEquals(ResponseType.AUTO, response.type());
        assertInstanceOf(AutoChatData.class, response.data());
        AutoChatData data = (AutoChatData) response.data();
        assertEquals(2, data.blocks().size());
        assertEquals("MESSAGE", data.blocks().get(0).type());
        assertEquals("WORKOUT_PLAN", data.blocks().get(1).type());
        assertNotNull(data.action());
        assertEquals(actionId, data.action().id());
        verify(actions).createPending(eq(userId), any(WorkoutPlanData.class));
    }

    @Test
    void disabledWorkoutEntitlementKeepsExplicitPlanDisplayOnly() {
        when(pro.getWorkoutPlanAccess()).thenReturn(FeatureAccess.DISABLED);
        when(ai.generate(any(AiRouter.CallContext.class), any(AiRequest.class)))
                .thenReturn(new AiResponse(WORKOUT_JSON, AiProviderType.OPENROUTER, "test-model", 1, 1, 1));

        ChatResponse response = service.chat(userId, null, "Create a workout plan",
                null, ResponseType.WORKOUT_PLAN, null);

        assertInstanceOf(WorkoutPlanData.class, response.data());
        assertFalse(response.data() instanceof ActionableWorkoutPlanData);
        verify(actions, never()).createPending(any(), any());
    }

    @Test
    void ordinaryTextResponseNeverCreatesAnAction() {
        ChatResponse response = service.chat(userId, null, "How should I recover?",
                null, ResponseType.TEXT, null);

        assertEquals(ResponseType.TEXT, response.type());
        assertNull(response.data());
        verify(actions, never()).createPending(any(), any());
    }

    private WorkoutActionData pendingAction(WorkoutPlanData payload) {
        Instant created = Instant.parse("2026-12-18T10:00:00Z");
        return new WorkoutActionData(actionId, "ADD_WORKOUT_TO_EXISTING_PLAN", "PENDING",
                created, created.plusSeconds(3600), payload);
    }
}
