package com.ft.forma.support;

import com.ft.forma.config.JsonSupport;
import com.ft.forma.dto.SupportDtos;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.service.SupportService;
import com.ft.forma.repository.support.SupportInternalNoteRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Privacy boundaries of the support DTOs and services (structural, no database needed). */
class SupportDtoPrivacyTest {

    private static Set<String> names(Class<?> record) {
        Set<String> out = new TreeSet<>();
        for (RecordComponent c : record.getRecordComponents()) out.add(c.getName());
        return out;
    }

    @Test
    void userRequestBodiesCarryExactlyTheirOwnFields() {
        assertEquals(new TreeSet<>(List.of("subject", "category", "firstMessage")), names(CreateTicketRequest.class));
        assertEquals(Set.of("body"), names(SendMessageRequest.class));
    }

    @Test
    void privilegedJsonFieldsFromAClientAreIgnoredNotBound() throws Exception {
        String json = "{\"subject\":\"Hi\",\"category\":\"OTHER\",\"firstMessage\":\"Hello\","
                + "\"status\":\"RESOLVED\",\"assigneeId\":\"" + UUID.randomUUID() + "\",\"userId\":\"" + UUID.randomUUID() + "\","
                + "\"role\":\"ADMIN\",\"authorSide\":\"ADMIN\",\"plan\":\"PREMIUM\",\"internal\":true}";
        CreateTicketRequest r = JsonSupport.MAPPER.readValue(json, CreateTicketRequest.class);
        assertEquals("Hi", r.subject());
        assertEquals("OTHER", r.category().name());
        assertEquals("Hello", r.firstMessage());

        SendMessageRequest m = JsonSupport.MAPPER.readValue(
                "{\"body\":\"x\",\"authorSide\":\"ADMIN\",\"userId\":\"" + UUID.randomUUID() + "\",\"status\":\"CLOSED\"}",
                SendMessageRequest.class);
        assertEquals("x", m.body());
    }

    @Test
    void anUnknownCategoryIsRejectedByTheFixedEnum() {
        assertThrows(Exception.class, () -> JsonSupport.MAPPER.readValue(
                "{\"subject\":\"Hi\",\"category\":\"MY_OWN\",\"firstMessage\":\"Hello\"}", CreateTicketRequest.class));
    }

    @Test
    void userFacingViewsHaveNoAdminOrInternalData() {
        List<Class<?>> userViews = List.of(TicketView.class, MessageView.class, CreateTicketResponse.class, UnreadCountResponse.class);
        for (Class<?> view : userViews) {
            for (String n : names(view)) {
                String l = n.toLowerCase(Locale.ROOT);
                for (String banned : List.of("note", "internal", "assign", "authoruserid", "password", "token", "email", "requester", "admin")) {
                    assertFalse(l.contains(banned), view.getSimpleName() + " exposes '" + n + "'");
                }
            }
        }
        assertEquals(Set.of("id", "authorSide", "body", "createdAt"), names(MessageView.class));
    }

    @Test
    void userMessageJsonHasNoAuthorId() throws Exception {
        String json = JsonSupport.MAPPER.writeValueAsString(
                new MessageView(UUID.randomUUID().toString(), "ADMIN", "hello", Instant.parse("2026-12-12T10:00:00Z")));
        assertFalse(json.toLowerCase(Locale.ROOT).contains("authoruserid"));
    }

    @Test
    void requesterIdentityIsLimitedToSupportFields() {
        assertEquals(new TreeSet<>(List.of("id", "publicId", "name", "email", "accountCreatedAt")), names(Requester.class));
        for (String n : names(AdminTicketView.class)) {
            String l = n.toLowerCase(Locale.ROOT);
            for (String banned : List.of("password", "hash", "token", "weight", "height", "health", "plan", "role")) {
                assertFalse(l.contains(banned), "AdminTicketView exposes '" + n + "'");
            }
        }
    }

    @Test
    void theUserSideServiceCanNotReachInternalNotes() {
        for (Constructor<?> c : SupportService.class.getDeclaredConstructors()) {
            for (Class<?> p : c.getParameterTypes()) assertNotEquals(SupportInternalNoteRepository.class, p);
        }
        for (Field f : SupportService.class.getDeclaredFields()) {
            assertNotEquals(SupportInternalNoteRepository.class, f.getType());
        }
    }

    @Test
    void validationLimitsAreTheDocumentedOnes() {
        assertEquals(120, SupportDtos.SUBJECT_MAX);
        assertEquals(4000, SupportDtos.MESSAGE_MAX);
        assertEquals(2000, SupportDtos.NOTE_MAX);
    }
}
