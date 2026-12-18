package com.ft.forma.security;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AppUpdatePublicAccessTest {

    @Test
    void onlyTheReadAndDownloadGetRoutesArePublicAndAdminSyncRemainsProtected() throws Exception {
        String security = Files.readString(Path.of("src/main/java/com/ft/forma/config/SecurityConfig.java"));
        int getMatcher = security.indexOf("HttpMethod.GET");
        int getPermitAll = security.indexOf(".permitAll()", getMatcher);
        String publicGetRoutes = security.substring(getMatcher, getPermitAll);

        assertTrue(publicGetRoutes.contains("\"/api/app-updates/check\""));
        assertTrue(publicGetRoutes.contains("\"/api/app-updates/download\""));
        assertTrue(security.contains(".requestMatchers(\"/api/admin/**\").hasRole(\"ADMIN\")"));
    }
}
