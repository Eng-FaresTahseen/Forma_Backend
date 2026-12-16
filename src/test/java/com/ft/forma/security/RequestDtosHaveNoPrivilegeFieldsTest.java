package com.ft.forma.security;

import com.ft.forma.dto.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Mass-assignment guard: no request body the API accepts can carry a role, plan or subscription field.
 * Every @RequestBody type of the controllers is listed here; add new request types to the list.
 */
class RequestDtosHaveNoPrivilegeFieldsTest {

    private static final Set<String> FORBIDDEN = Set.of(
            "role", "roles", "admin", "isadmin", "authority", "authorities",
            "plan", "subscription", "subscriptionplan", "subscriptionexpiresat", "premium", "ispremium", "userid");

    private static final List<Class<?>> REQUEST_BODIES = List.of(
            SignupRequest.class, LoginRequest.class, RefreshTokenRequest.class, LogoutRequest.class,
            EmailVerificationDtos.VerifyEmailRequest.class, EmailVerificationDtos.ResendVerificationRequest.class,
            ProfileDtos.OnboardingRequest.class,
            CoachDtos.ChatRequest.class,
            CoachConversationDtos.CreateConversationRequest.class, CoachConversationDtos.SendMessageRequest.class,
            GroupDtos.CreateCrewRequest.class, GroupDtos.JoinRequest.class,
            NutritionDtos.FoodLogRequest.class, NutritionDtos.WaterRequest.class,
            ProgressDtos.WeightRequest.class,
            WorkoutDtos.AddExerciseRequest.class, WorkoutDtos.UpdateExerciseRequest.class,
            WorkoutDtos.ReorderRequest.class, WorkoutDtos.SessionLogRequest.class,
            SubscriptionDtos.CreateRequest.class,
            SupportDtos.CreateTicketRequest.class, SupportDtos.SendMessageRequest.class,
            SupportDtos.AdminStatusRequest.class, SupportDtos.AssignRequest.class, SupportDtos.NoteRequest.class,
            FaqDtos.CreateFaqRequest.class, FaqDtos.UpdateFaqRequest.class, FaqDtos.SetActiveRequest.class,
            RedemptionCodeDtos.CreateCodeRequest.class, RedemptionCodeDtos.RedeemRequest.class,
            AppUpdateDtos.SyncReleaseRequest.class);

    @Test
    void noRequestBodyHasARoleOrPlanProperty() {
        for (Class<?> type : REQUEST_BODIES) {
            for (Field f : type.getDeclaredFields()) check(type, f.getName());
            for (Method m : type.getDeclaredMethods()) {
                String n = m.getName();
                if (n.startsWith("set") && n.length() > 3) check(type, n.substring(3));
            }
        }
    }

    private static void check(Class<?> type, String property) {
        if (FORBIDDEN.contains(property.toLowerCase(Locale.ROOT))) {
            fail(type.getSimpleName() + " exposes the privileged property '" + property + "'");
        }
    }
}
