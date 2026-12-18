package com.ft.forma.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CorsConfigurationTest {

    private final SecurityConfig securityConfig = new SecurityConfig();

    @Test
    void parsesMultipleExactOriginsAndAllowsExpectedBrowserMethods() {
        CorsConfigurationSource source = securityConfig.corsConfigurationSource(
                " https://dashboard.example.com,https://admin.example.com , ,https://dashboard.example.com ",
                false
        );

        CorsConfiguration configuration = source.getCorsConfiguration(request("/api/coach/status"));

        assertNotNull(configuration);
        assertEquals(List.of("https://dashboard.example.com", "https://admin.example.com"),
                configuration.getAllowedOrigins());
        assertEquals(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"),
                configuration.getAllowedMethods());
        assertEquals(List.of("*"), configuration.getAllowedHeaders());
        assertFalse(Boolean.TRUE.equals(configuration.getAllowCredentials()));
        assertEquals(3600L, configuration.getMaxAge());
    }

    @Test
    void emptyEnvironmentValueAllowsNoBrowserOrigins() {
        CorsConfigurationSource source = securityConfig.corsConfigurationSource("  ,  ", false);

        CorsConfiguration configuration = source.getCorsConfiguration(request("/api/coach/status"));

        assertNotNull(configuration);
        assertTrue(configuration.getAllowedOrigins().isEmpty());
        assertNull(configuration.checkOrigin("https://unconfigured.example.com"));
    }

    @Test
    void credentialsAreDisabledByDefaultButCanBeExplicitlyConfigured() {
        CorsConfigurationSource source = securityConfig.corsConfigurationSource(
                "https://dashboard.example.com", true
        );

        CorsConfiguration configuration = source.getCorsConfiguration(request("/api/coach/status"));

        assertNotNull(configuration);
        assertTrue(Boolean.TRUE.equals(configuration.getAllowCredentials()));
        assertNull(configuration.checkOrigin("https://not-allowed.example.com"));
    }

    private static MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(path);
        return request;
    }
}
