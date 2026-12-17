package com.ft.forma.controller;

import com.ft.forma.dto.CoachConversationDtos.*;
import com.ft.forma.dto.CoachDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.CoachConversationService;
import com.ft.forma.dto.FoodAnalysisDtos.FoodAnalysisResponse;
import com.ft.forma.dto.FoodAnalysisDtos.ImageUsageResponse;
import com.ft.forma.service.AiQuotaUsageService;
import com.ft.forma.service.AiTokenUsageService;
import com.ft.forma.service.CoachQuotaService;
import com.ft.forma.service.CoachService;
import com.ft.forma.service.CoachStatusService;
import com.ft.forma.service.FoodAnalysisService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

import java.util.List;
import java.util.UUID;

/**
 * The AI coach API. The user is always the authenticated one (JWT); a user id is never read from
 * a request. See docs/COACH_API.md.
 */
@RestController
@RequestMapping("/api/coach")
public class CoachController {

    private final CoachService coachService;
    private final CoachConversationService conversations;
    private final FoodAnalysisService foodAnalysis;
    private final AiTokenUsageService tokenUsage;
    private final CoachQuotaService quota;
    private final AiQuotaUsageService quotaUsage;
    private final CoachStatusService statusService;

    public CoachController(CoachService coachService, CoachConversationService conversations,
                           FoodAnalysisService foodAnalysis, AiTokenUsageService tokenUsage,
                           CoachQuotaService quota, AiQuotaUsageService quotaUsage,
                           CoachStatusService statusService) {
        this.statusService = statusService;
        this.quotaUsage = quotaUsage;
        this.tokenUsage = tokenUsage;
        this.quota = quota;
        this.coachService = coachService;
        this.conversations = conversations;
        this.foodAnalysis = foodAnalysis;
    }

    /**
     * Original endpoint. A plain request (no conversationId, TEXT or no responseType) behaves exactly
     * as before. conversationId continues a saved conversation; responseType asks for a plan.
     */
    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        UUID userId = CurrentUser.id();
        boolean plain = request.conversationId() == null
                && (request.responseType() == null || request.responseType() == ResponseType.TEXT);
        if (plain) {
            return coachService.chat(userId, request.message(), request.history());
        }
        return conversations.chat(userId, request.conversationId(), request.message(), request.history(),
                request.responseType(), request.clientMessageId());
    }

    @GetMapping("/status")
    public CoachStatusResponse status() {
        return statusService.status(CurrentUser.id());
    }

    @GetMapping("/usage")
    public UsageResponse usage() {
        UsageResponse base = coachService.usage(CurrentUser.id());
        TokenUsageSummary tokens = null;
        try { // informational only: never let it break the allowance numbers
            tokens = tokenUsage.summary(CurrentUser.id(), quota.periodStart(), quota.periodEnd());
        } catch (RuntimeException ignored) { }
        MonthlyUsage monthly = null;
        try { // 3C-2E: the caller's own current-month token allowance; informational, never breaks the daily numbers
            monthly = quotaUsage.currentMonth(CurrentUser.id()).orElse(null);
        } catch (RuntimeException ignored) { }
        return new UsageResponse(base.plan(), base.remaining(), base.dailyLimit(), tokens, monthly);
    }

    // ---------------------------------------------------------------- food photo analysis (2B)

    /**
     * multipart/form-data: part "image" (one JPEG/PNG/WebP, required), optional text part "note"
     * (<= 300 chars). Pro only (plan read from the database). Nothing is stored or saved.
     */
    @PostMapping(value = "/food-analysis", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FoodAnalysisResponse foodAnalysis(
            @RequestPart(value = "image", required = false) MultipartFile image,
            @RequestParam(value = "note", required = false) String note
    ) {
        UUID userId = CurrentUser.id();
        if (image == null || image.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please attach a photo in the \"image\" part.");
        }
        byte[] bytes;
        try {
            bytes = image.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The photo could not be read. Please try again.");
        }
        return foodAnalysis.analyze(userId, bytes, image.getContentType(), image.getOriginalFilename(), note);
    }

    /** Photo analyses left today, without using one. */
    @GetMapping("/food-analysis/usage")
    public ImageUsageResponse foodAnalysisUsage() {
        return foodAnalysis.usage(CurrentUser.id());
    }

    // ---------------------------------------------------------------- saved conversations

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationDto create(@Valid @RequestBody(required = false) CreateConversationRequest request) {
        return conversations.createConversation(CurrentUser.id(), request == null ? null : request.title());
    }

    @GetMapping("/conversations")
    public List<ConversationDto> list(
            @RequestParam(defaultValue = "false") boolean archived,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return conversations.listConversations(CurrentUser.id(), archived, page, size);
    }

    @GetMapping("/conversations/{id}")
    public ConversationDto get(@PathVariable UUID id) {
        return conversations.getConversation(CurrentUser.id(), id);
    }

    @GetMapping("/conversations/{id}/messages")
    public MessagePageDto messages(
            @PathVariable UUID id,
            @RequestParam(required = false) Long before,
            @RequestParam(defaultValue = "30") int limit
    ) {
        return conversations.messages(CurrentUser.id(), id, before, limit);
    }

    @PostMapping("/conversations/{id}/messages")
    public ChatResponse send(@PathVariable UUID id, @Valid @RequestBody SendMessageRequest request) {
        return conversations.chat(CurrentUser.id(), id, request.message(), null,
                request.responseType(), request.clientMessageId());
    }

    @PostMapping("/conversations/{id}/archive")
    public ConversationDto archive(@PathVariable UUID id) {
        return conversations.setArchived(CurrentUser.id(), id, true);
    }

    @PostMapping("/conversations/{id}/unarchive")
    public ConversationDto unarchive(@PathVariable UUID id) {
        return conversations.setArchived(CurrentUser.id(), id, false);
    }

    @DeleteMapping("/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        conversations.deleteConversation(CurrentUser.id(), id);
    }
}
