package com.ft.forma.security;

import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.ft.forma.security.AdminBootstrap.Result.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** First-admin provisioning with a mocked repository (the atomic SQL itself is a checklist item). */
class AdminBootstrapTest {

    private final UserRepository users = mock(UserRepository.class);
    private final UUID id = UUID.randomUUID();

    private AdminBootstrap with(String configured) {
        return new AdminBootstrap(users, configured);
    }

    @Test
    void disabledByDefaultAndTouchesNothing() {
        assertEquals(DISABLED, with("").bootstrap());
        assertEquals(DISABLED, with("   ").bootstrap());
        assertEquals(DISABLED, with(null).bootstrap());
        verifyNoInteractions(users);
    }

    @Test
    void invalidUuidChangesNothing() {
        assertEquals(INVALID_ID, with("admin@example.com").bootstrap());
        verify(users, never()).promoteToAdminIfNoAdmin(any());
    }

    @Test
    void promotesTheConfiguredExistingAccountWhenNoAdminExists() {
        when(users.existsByRole("ADMIN")).thenReturn(false);
        when(users.existsById(id)).thenReturn(true);
        when(users.promoteToAdminIfNoAdmin(id)).thenReturn(1);
        assertEquals(PROMOTED, with(id.toString()).bootstrap());
        verify(users).promoteToAdminIfNoAdmin(id);
    }

    @Test
    void neverCreatesAnAccountAndIgnoresAnUnknownId() {
        when(users.existsByRole("ADMIN")).thenReturn(false);
        when(users.existsById(id)).thenReturn(false);
        assertEquals(USER_NOT_FOUND, with(id.toString()).bootstrap());
        verify(users, never()).promoteToAdminIfNoAdmin(any());
        verify(users, never()).save(any());
    }

    @Test
    void isIgnoredOnceAnyAdminExists_soARestartCannotRepromoteADemotedAccount() {
        when(users.existsByRole("ADMIN")).thenReturn(true);
        assertEquals(ADMIN_ALREADY_EXISTS, with(id.toString()).bootstrap());
        verify(users, never()).promoteToAdminIfNoAdmin(any());
    }

    @Test
    void losingTheRaceToAnotherInstanceIsHarmless() {
        when(users.existsByRole("ADMIN")).thenReturn(false);
        when(users.existsById(id)).thenReturn(true);
        when(users.promoteToAdminIfNoAdmin(id)).thenReturn(0);
        assertEquals(ADMIN_ALREADY_EXISTS, with(id.toString()).bootstrap());
    }

    @Test
    void aDatabaseProblemNeverStopsStartup() {
        when(users.existsByRole("ADMIN")).thenThrow(new IllegalStateException("db"));
        assertDoesNotThrow(() -> assertEquals(FAILED, with(id.toString()).bootstrap()));
    }
}
