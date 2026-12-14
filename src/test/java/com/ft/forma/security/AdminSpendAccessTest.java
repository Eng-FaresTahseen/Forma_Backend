package com.ft.forma.security;

import com.ft.forma.controller.AdminAiSpendController;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spend data is admin-only (3B-3): every spend endpoint sits under /api/admin/**, which SecurityConfig restricts to
 * ROLE_ADMIN (anonymous -> 401, signed-in USER -> 403, see JwtAuthenticationFilterTest for the role loading), and the
 * controller is read-only.
 */
class AdminSpendAccessTest {

    @Test
    void theSpendControllerLivesUnderTheAdminOnlyPrefixAndIsReadOnly() {
        RequestMapping base = AdminAiSpendController.class.getAnnotation(RequestMapping.class);
        assertNotNull(base);
        assertTrue(base.value()[0].startsWith("/api/admin/"));
        for (Method m : AdminAiSpendController.class.getDeclaredMethods()) {
            assertNotNull(m.getAnnotation(GetMapping.class), m.getName() + " must be a GET (no way to change a budget over HTTP)");
        }
    }

    @Test
    void securityConfigRestrictsTheAdminPrefixToTheAdminRole() throws Exception {
        String src = Files.readString(Path.of("src/main/java/com/ft/forma/config/SecurityConfig.java"));
        assertTrue(src.contains("requestMatchers(\"/api/admin/**\").hasRole(\"ADMIN\")"));
    }

    @Test
    void noUserFacingClassReceivesTheSpendAdminService() throws Exception {
        for (String file : new String[]{"CoachController", "NutritionController", "ProfileController", "ProgressController", "WorkoutController"}) {
            String src = Files.readString(Path.of("src/main/java/com/ft/forma/controller/" + file + ".java"));
            assertFalse(src.contains("AiSpendAdminService") || src.contains("AdminSpendDtos"), file);
        }
    }
}
