package com.ft.forma.service;

import com.ft.forma.dto.FaqDtos.*;
import com.ft.forma.entity.faq.FaqCategory;
import com.ft.forma.entity.faq.FaqEntry;
import com.ft.forma.repository.faq.FaqEntryRepository;
import com.ft.forma.repository.identity.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** FAQ rules with mocked repositories (SQL ordering/paging is a local-checklist item). */
class FaqServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final FaqEntryRepository faq = mock(FaqEntryRepository.class);
    private final FaqService service = new FaqService(users, faq, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID admin = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    private void asAdmin() {
        when(users.findRoleNameById(admin)).thenReturn(Optional.of("ADMIN"));
    }

    private static ResponseStatusException status(int code, Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(code, e.getStatusCode().value());
        return e;
    }

    private FaqEntry entry(boolean active) {
        FaqEntry f = new FaqEntry("Q?", "A.", FaqCategory.GENERAL, 1, active, admin, NOW.minusSeconds(60));
        ReflectionTestUtils.setField(f, "id", UUID.randomUUID());
        return f;
    }

    @Test
    void userListReadsActiveEntriesOnlyAndHidesAdminFields() {
        FaqEntry f = entry(true);
        when(faq.findByActiveTrue(any(Pageable.class))).thenReturn(new PageImpl<>(List.of(f)));
        var page = service.listActive(null, null, null);
        assertEquals(1, page.items().size());
        assertEquals("Q?", page.items().get(0).question());
        verify(faq, never()).findAll(any(Pageable.class));
        verify(faq, never()).findByActive(anyBoolean(), any());
        verifyNoInteractions(users); // no role check needed, and no admin identity in FaqView
        for (var rc : FaqView.class.getRecordComponents()) {
            assertNotEquals("active", rc.getName());
            assertFalse(rc.getName().startsWith("created") || rc.getName().startsWith("updated"));
        }
    }

    @Test
    void userListFiltersByCategoryAndValidatesPaging() {
        when(faq.findByActiveTrueAndCategory(eq(FaqCategory.ACCOUNT), any(Pageable.class))).thenReturn(Page.empty());
        service.listActive(FaqCategory.ACCOUNT, 0, 50);
        verify(faq).findByActiveTrueAndCategory(eq(FaqCategory.ACCOUNT), any(Pageable.class));
        status(400, () -> service.listActive(null, 0, 201));
        status(400, () -> service.listActive(null, 0, 0));
        status(400, () -> service.listActive(null, -1, 10));
    }

    @Test
    void everyManagementMethodRefusesAUserWithoutTouchingTheRepository() {
        when(users.findRoleNameById(user)).thenReturn(Optional.of("USER"));
        UUID id = UUID.randomUUID();
        status(403, () -> service.adminList(user, null, null, null, null));
        status(403, () -> service.adminGet(user, id));
        status(403, () -> service.create(user, new CreateFaqRequest("q", "a", FaqCategory.OTHER, null, null)));
        status(403, () -> service.update(user, id, new UpdateFaqRequest("q", "a", FaqCategory.OTHER, 1)));
        status(403, () -> service.setActive(user, id, new SetActiveRequest(false)));
        verifyNoInteractions(faq);
    }

    @Test
    void createTrimsDefaultsAndRecordsTheAdmin() {
        asAdmin();
        when(faq.save(any())).thenAnswer(inv -> inv.getArgument(0));
        AdminFaqView v = service.create(admin, new CreateFaqRequest("  How do I log in?  ", "  Use your email.\nThen your password.  ",
                FaqCategory.ACCOUNT, null, null));
        assertEquals("How do I log in?", v.question());
        assertEquals("Use your email.\nThen your password.", v.answer());
        assertEquals(0, v.displayOrder());
        assertTrue(v.active());
        assertEquals(admin, v.createdBy());
        assertEquals(NOW, v.createdAt());
    }

    @Test
    void createKeepsHtmlAsPlainTextAndCanStartInactive() {
        asAdmin();
        when(faq.save(any())).thenAnswer(inv -> inv.getArgument(0));
        AdminFaqView v = service.create(admin, new CreateFaqRequest("<b>Q</b>", "<script>x</script>", FaqCategory.OTHER, 7, false));
        assertEquals("<b>Q</b>", v.question());           // stored as sent: clients render text, the server never emits HTML
        assertEquals("<script>x</script>", v.answer());
        assertFalse(v.active());
        assertEquals(7, v.displayOrder());
    }

    @Test
    void createRejectsBlankTooLongControlCharactersAndBadOrder() {
        asAdmin();
        status(400, () -> service.create(admin, new CreateFaqRequest("  ", "a", FaqCategory.OTHER, null, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q", "", FaqCategory.OTHER, null, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q".repeat(301), "a", FaqCategory.OTHER, null, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q", "a".repeat(4001), FaqCategory.OTHER, null, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q\u0000", "a", FaqCategory.OTHER, null, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q", "a", null, null, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q", "a", FaqCategory.OTHER, -1, null)));
        status(400, () -> service.create(admin, new CreateFaqRequest("q", "a", FaqCategory.OTHER, 100_001, null)));
        verify(faq, never()).save(any());
    }

    @Test
    void updateReplacesTheEditableFieldsButNotTheActiveFlag() {
        asAdmin();
        FaqEntry f = entry(false);
        when(faq.findById(f.getId())).thenReturn(Optional.of(f));
        when(faq.save(f)).thenReturn(f);
        AdminFaqView v = service.update(admin, f.getId(), new UpdateFaqRequest("New Q", "New A", FaqCategory.PRIVACY, 5));
        assertEquals("New Q", v.question());
        assertEquals(FaqCategory.PRIVACY, v.category());
        assertEquals(5, v.displayOrder());
        assertFalse(v.active());
        assertEquals(admin, v.updatedBy());
        status(404, () -> service.update(admin, UUID.randomUUID(), new UpdateFaqRequest("q", "a", FaqCategory.OTHER, 1)));
    }

    @Test
    void setActiveTogglesAndIsIdempotent() {
        asAdmin();
        FaqEntry f = entry(true);
        when(faq.findById(f.getId())).thenReturn(Optional.of(f));
        when(faq.save(f)).thenReturn(f);
        assertFalse(service.setActive(admin, f.getId(), new SetActiveRequest(false)).active());
        verify(faq, times(1)).save(f);
        assertFalse(service.setActive(admin, f.getId(), new SetActiveRequest(false)).active()); // same value: no write
        verify(faq, times(1)).save(f);
        assertTrue(service.setActive(admin, f.getId(), new SetActiveRequest(true)).active());
        status(400, () -> service.setActive(admin, f.getId(), new SetActiveRequest(null)));
    }

    @Test
    void adminListPicksTheRightFinder() {
        asAdmin();
        when(faq.findAll(any(Pageable.class))).thenReturn(Page.empty());
        when(faq.findByActive(anyBoolean(), any())).thenReturn(Page.empty());
        when(faq.findByCategory(any(), any())).thenReturn(Page.empty());
        when(faq.findByActiveAndCategory(anyBoolean(), any(), any())).thenReturn(Page.empty());
        service.adminList(admin, null, null, null, null);
        service.adminList(admin, false, null, null, null);
        service.adminList(admin, null, FaqCategory.WORKOUT, null, null);
        service.adminList(admin, true, FaqCategory.WORKOUT, null, null);
        verify(faq).findAll(any(Pageable.class));
        verify(faq).findByActive(eq(false), any());
        verify(faq).findByCategory(eq(FaqCategory.WORKOUT), any());
        verify(faq).findByActiveAndCategory(eq(true), eq(FaqCategory.WORKOUT), any());
        ArgumentCaptor<Pageable> c = ArgumentCaptor.forClass(Pageable.class);
        verify(faq).findByActive(eq(false), c.capture());
        assertEquals(100, c.getValue().getPageSize());
    }

    @Test
    void adminGetUnknownIs404() {
        asAdmin();
        when(faq.findById(any())).thenReturn(Optional.empty());
        status(404, () -> service.adminGet(admin, UUID.randomUUID()));
    }
}
