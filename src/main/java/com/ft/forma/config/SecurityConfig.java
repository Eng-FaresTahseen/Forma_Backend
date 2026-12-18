package com.ft.forma.config;

import com.ft.forma.security.JwtAuthenticationFilter;
import com.ft.forma.security.RateLimitFilter;
import com.ft.forma.security.UserRoleResolver;
import com.ft.forma.security.UserVerificationResolver;
import com.ft.forma.service.JwtService;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtService jwtService,
            UserRoleResolver roleResolver,
            UserVerificationResolver verificationResolver,
            CorsConfigurationSource corsConfigurationSource
    ) throws Exception {

        JwtAuthenticationFilter jwtFilter =
                new JwtAuthenticationFilter(jwtService, roleResolver, verificationResolver);

        // Not a @Bean on purpose: a Filter bean would also be registered a second time
        // as a plain servlet filter, outside the security chain.
        RateLimitFilter rateLimitFilter = new RateLimitFilter();

        http
                // Handle browser preflight requests before JWT authentication.
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())

                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                // 401 = missing/expired access token: the app then refreshes it.
                // Always JSON in the shape {"message": ...}, never an HTML error page.
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, authException) ->
                                writeJson(response, HttpStatus.UNAUTHORIZED, "Please log in again."))
                        .accessDeniedHandler((request, response, accessDenied) ->
                                writeJson(response, HttpStatus.FORBIDDEN, "You are not allowed to do that."))
                )

                .authorizeHttpRequests(auth -> auth
                        // Administrators only. Anonymous -> 401 (entry point above), signed-in USER -> 403
                        // (access denied handler above). The role comes from the database, see JwtAuthenticationFilter.
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/auth/signup",
                                "/api/auth/login",
                                // Google Sign-In: public, the Google ID token is the credential.
                                "/api/auth/google",
                                "/api/auth/logout",
                                "/api/auth/refresh",
                                // Email verification (Session 1): public, the caller may not be able to sign in yet.
                                "/api/auth/verify-email",
                                "/api/auth/resend-verification",
                                // Forgot password: public, the caller cannot sign in (that is the point).
                                "/api/auth/forgot-password",
                                "/api/auth/reset-password"
                        ).permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/"
                        ).permitAll()

                        .anyRequest().authenticated()
                )

                .addFilterBefore(
                        jwtFilter,
                        UsernamePasswordAuthenticationFilter.class
                )

                // After the JWT filter so per-user limits can see who is calling.
                .addFilterAfter(
                        rateLimitFilter,
                        JwtAuthenticationFilter.class
                );

        return http.build();
    }

    /**
     * Central CORS policy for browser clients such as the Angular dashboard.
     * CORS_ALLOWED_ORIGINS is a comma-separated list of exact origins (scheme + host + optional port),
     * without paths or trailing slashes. Credentials default to false because the API uses bearer JWTs.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:}") String allowedOrigins,
            @Value("${app.cors.allow-credentials:false}") boolean allowCredentials
    ) {
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .distinct()
                .toList();

        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(allowCredentials);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    /**
     * Forma has no username/password login through Spring Security (formLogin and httpBasic are
     * disabled; passwords are checked in AuthService). Declaring this bean stops Spring Boot from
     * creating its default in-memory user with a generated password that it logs at startup.
     * It can never authenticate anyone.
     */
    @Bean
    public UserDetailsService noInMemoryUsers() {
        return username -> {
            throw new UsernameNotFoundException("Password login through Spring Security is not used.");
        };
    }

    private static void writeJson(HttpServletResponse response, HttpStatus status, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"status\":" + status.value()
                        + ",\"error\":\"" + status.name() + "\""
                        + ",\"message\":\"" + message + "\"}");
    }
}
