package com.ft.forma.controller;

import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.dto.SupportDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.SupportService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * A signed-in user's own support tickets. The requester/author is always CurrentUser.id(); no user id, status,
 * assignee or author side is read from the request. Another user's ticket id answers 404.
 */
@RestController
@RequestMapping("/api/support")
public class SupportController {

    private static final String KEY = "Idempotency-Key";

    private final SupportService service;

    public SupportController(SupportService service) {
        this.service = service;
    }

    @PostMapping("/tickets")
    public ResponseEntity<CreateTicketResponse> create(@Valid @RequestBody CreateTicketRequest body,
                                                       @RequestHeader(value = KEY, required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(CurrentUser.id(), body, key));
    }

    @GetMapping("/tickets")
    public PageOf<TicketView> list(@RequestParam(required = false) Integer page,
                                   @RequestParam(required = false) Integer size) {
        return service.listMine(CurrentUser.id(), page, size);
    }

    @GetMapping("/tickets/{ticketId}")
    public TicketView get(@PathVariable UUID ticketId) {
        return service.getMine(CurrentUser.id(), ticketId);
    }

    @GetMapping("/tickets/{ticketId}/messages")
    public PageOf<MessageView> messages(@PathVariable UUID ticketId,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer size) {
        return service.messagesMine(CurrentUser.id(), ticketId, page, size);
    }

    @PostMapping("/tickets/{ticketId}/messages")
    public ResponseEntity<MessageView> post(@PathVariable UUID ticketId, @Valid @RequestBody SendMessageRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.post(CurrentUser.id(), ticketId, body));
    }

    @PostMapping("/tickets/{ticketId}/close")
    public TicketView close(@PathVariable UUID ticketId) {
        return service.close(CurrentUser.id(), ticketId);
    }

    @PostMapping("/tickets/{ticketId}/read")
    public TicketView read(@PathVariable UUID ticketId) {
        return service.markRead(CurrentUser.id(), ticketId);
    }

    @GetMapping("/unread-count")
    public UnreadCountResponse unread() {
        return service.unread(CurrentUser.id());
    }
}
