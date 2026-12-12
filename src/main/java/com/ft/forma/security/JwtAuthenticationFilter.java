package com.ft.forma.security;

import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.service.JwtService;

import io.jsonwebtoken.JwtException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns a valid access token into an authenticated request.
 *
 * The token only proves WHO the caller is (its subject). The role is never read from the token,
 * a header, a query parameter or a request body: it is loaded from the database on every
 * request through {@link UserRoleResolver}, so a promotion or demotion applies immediately and
 * old tokens (which carry no role) keep working with whatever role the account has now. The
 * principal stays the user id as a String (CurrentUser and RateLimitFilter rely on that).
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtService jwtService;
    private final UserRoleResolver roles;

    public JwtAuthenticationFilter(JwtService jwtService, UserRoleResolver roles) {
        this.jwtService = jwtService;
        this.roles = roles;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {

            String token = header.substring(7);

            try {
                String userId = jwtService.extractUserId(token);
                if (userId == null) {
                    throw new IllegalArgumentException("token has no subject");
                }

                // An account that no longer exists is not authenticated (401), whatever the token says.
                Optional<UserRole> role = roles.resolve(UUID.fromString(userId));

                if (role.isPresent()) {
                    var authentication =
                            new UsernamePasswordAuthenticationToken(
                                    userId,
                                    null,
                                    List.of(new SimpleGrantedAuthority(role.get().authority()))
                            );

                    authentication.setDetails(
                            new WebAuthenticationDetailsSource()
                                    .buildDetails(request)
                    );

                    SecurityContextHolder.getContext()
                            .setAuthentication(authentication);
                } else {
                    SecurityContextHolder.clearContext();
                }

            } catch (JwtException | IllegalArgumentException ex) {
                SecurityContextHolder.clearContext();
            } catch (DataAccessException ex) {
                // Fail closed, but do not tell the app to "log in again" because of a database outage.
                SecurityContextHolder.clearContext();
                log.warn("Role lookup failed ({}); answering 503.", ex.getClass().getSimpleName());
                response.setStatus(503);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.getWriter().write(
                        "{\"status\":503,\"error\":\"SERVICE_UNAVAILABLE\","
                                + "\"message\":\"The server had a problem. Please try again.\"}");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }
}
