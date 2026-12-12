package com.ft.forma.security;

import com.ft.forma.entity.identity.UserRole;
import com.ft.forma.repository.identity.UserRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/** One indexed primary-key read per authenticated request (no entity loaded, no caching). */
@Component
public class DbUserRoleResolver implements UserRoleResolver {

    private final UserRepository users;

    public DbUserRoleResolver(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserRole> resolve(UUID userId) {
        return users.findRoleNameById(userId).map(UserRole::fromStored);
    }
}
