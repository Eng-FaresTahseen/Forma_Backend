package com.ft.forma.controller;

import com.ft.forma.dto.AdminSpendDtos.*;
import com.ft.forma.service.AiSpendAdminService;
import org.springframework.web.bind.annotation.*;

/**
 * Shared provider / platform spend visibility (3B-3). ADMIN-only through the /api/admin/** rule in
 * SecurityConfig (anonymous -> 401, signed-in USER -> 403). Read-only; there is no endpoint to change a budget:
 * ceilings are configuration.
 */
@RestController
@RequestMapping("/api/admin/ai-spend")
public class AdminAiSpendController {

    private final AiSpendAdminService service;

    public AdminAiSpendController(AiSpendAdminService service) {
        this.service = service;
    }

    /** Current daily and monthly spend versus ceilings, per provider and overall, with warning/hard-stop state. */
    @GetMapping("/overview")
    public Overview overview() {
        return service.overview();
    }

    /** Window history (newest first). Optional scope = ALL | GROQ | OPENROUTER | GEMINI, periodType = DAILY | MONTHLY. */
    @GetMapping("/periods")
    public PeriodPage periods(@RequestParam(required = false) Integer page,
                              @RequestParam(required = false) Integer size,
                              @RequestParam(required = false) String scope,
                              @RequestParam(required = false) String periodType) {
        return service.periodHistory(page, size, scope, periodType);
    }

    /** Reservations (newest first). kind = ALL | OPEN | UNKNOWN_COST | OVERRUN. */
    @GetMapping("/reservations")
    public ReservationPage reservations(@RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer size,
                                        @RequestParam(required = false) String kind) {
        return service.reservationList(page, size, kind);
    }
}
