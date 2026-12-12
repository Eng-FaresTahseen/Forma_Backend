package com.ft.forma.controller;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.entity.support.SupportCategory;
import com.ft.forma.entity.support.SupportTicketStatus;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.AdminSupportService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

/** Support administration. ADMIN-only through SecurityConfig (/api/admin/**); the service re-checks the DB role. */
@RestController
@RequestMapping("/api/admin/support")
public class AdminSupportController {

    private final AdminSupportService service;

    public AdminSupportController(AdminSupportService service) {
        this.service = service;
    }

    @GetMapping("/tickets")
    public PageOf<AdminTicketView> list(
            @RequestParam(required = false) SupportTicketStatus status,
            @RequestParam(required = false) SupportCategory category,
            @RequestParam(required = false) UUID requesterId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(required = false) Boolean unreadByAdmin,
            @RequestParam(required = false) Boolean awaitingAdmin,
            @RequestParam(required = false) Boolean assigned,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.list(CurrentUser.id(), status, category, requesterId, createdFrom, createdTo,
                unreadByAdmin, awaitingAdmin, assigned, assigneeId, page, size);
    }

    @GetMapping("/tickets/{ticketId}")
    public AdminTicketDetail get(@PathVariable UUID ticketId) {
        return service.get(CurrentUser.id(), ticketId);
    }

    @GetMapping("/tickets/{ticketId}/messages")
    public PageOf<AdminMessageView> messages(@PathVariable UUID ticketId,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer size) {
        return service.messages(CurrentUser.id(), ticketId, page, size);
    }

    @PostMapping("/tickets/{ticketId}/messages")
    public ResponseEntity<AdminMessageView> reply(@PathVariable UUID ticketId, @Valid @RequestBody SendMessageRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.reply(CurrentUser.id(), ticketId, body));
    }

    @PatchMapping("/tickets/{ticketId}/status")
    public AdminTicketView status(@PathVariable UUID ticketId, @Valid @RequestBody AdminStatusRequest body) {
        return service.changeStatus(CurrentUser.id(), ticketId, body);
    }

    @PutMapping("/tickets/{ticketId}/assignee")
    public AdminTicketView assign(@PathVariable UUID ticketId, @RequestBody AssignRequest body) {
        return service.assign(CurrentUser.id(), ticketId, body);
    }

    @GetMapping("/tickets/{ticketId}/notes")
    public PageOf<NoteView> notes(@PathVariable UUID ticketId,
                                  @RequestParam(required = false) Integer page,
                                  @RequestParam(required = false) Integer size) {
        return service.notes(CurrentUser.id(), ticketId, page, size);
    }

    @PostMapping("/tickets/{ticketId}/notes")
    public ResponseEntity<NoteView> addNote(@PathVariable UUID ticketId, @Valid @RequestBody NoteRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addNote(CurrentUser.id(), ticketId, body));
    }

    @PostMapping("/tickets/{ticketId}/read")
    public AdminTicketView read(@PathVariable UUID ticketId) {
        return service.markRead(CurrentUser.id(), ticketId);
    }

    @GetMapping("/summary")
    public SummaryView summary() {
        return service.summary(CurrentUser.id());
    }
}
