package com.ft.forma.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import static org.junit.jupiter.api.Assertions.*;

class WebCorsConfigTest {

    @Test
    void allowsOnlyConfiguredOriginsAndWebsiteApiMethods() {
        CorsConfigurationSource source = new WebCorsConfig()
                .corsConfigurationSource("https://forma.example, http://localhost:4200");

        assertOrigin(source, "https://forma.example", true);
        assertOrigin(source, "http://localhost:4200", true);
        assertOrigin(source, "https://untrusted.example", false);

        CorsConfiguration configuration = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/app-updates/check"));
        assertNotNull(configuration);
        assertEquals(java.util.List.of("GET", "POST", "OPTIONS"), configuration.getAllowedMethods());
        assertEquals(java.util.List.of("Accept", "Authorization", "Content-Type"), configuration.getAllowedHeaders());
        assertNull(configuration.getAllowCredentials());
        assertNull(source.getCorsConfiguration(new MockHttpServletRequest("GET", "/private")));
    }

    private static void assertOrigin(CorsConfigurationSource source, String origin, boolean allowed) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/app-updates/check");
        request.addHeader("Origin", origin);
        CorsConfiguration configuration = source.getCorsConfiguration(request);
        assertNotNull(configuration);
        assertEquals(allowed, configuration.checkOrigin(origin) != null);
    }
}
