package com.ft.forma.security;

import com.ft.forma.entity.identity.UserRole;

import java.util.Optional;
import java.util.UUID;

/**
 * Looks up the CURRENT role of a user. The JWT carries no role: it only proves who the caller
 * is, and the role is read from the database on every authenticated request, so a promotion
 * or demotion applies immediately. Empty = the user no longer exists.
 */
public interface UserRoleResolver {

    Optional<UserRole> resolve(UUID userId);
}
