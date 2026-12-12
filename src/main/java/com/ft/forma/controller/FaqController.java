package com.ft.forma.controller;

import com.ft.forma.dto.FaqDtos.FaqView;
import com.ft.forma.dto.SubscriptionDtos.PageOf;
import com.ft.forma.entity.faq.FaqCategory;
import com.ft.forma.service.FaqService;
import org.springframework.web.bind.annotation.*;

/** FAQ for any signed-in user: ACTIVE entries only (needs a valid access token through the default security rule). */
@RestController
@RequestMapping("/api/faq")
public class FaqController {

    private final FaqService service;

    public FaqController(FaqService service) {
        this.service = service;
    }

    @GetMapping
    public PageOf<FaqView> list(@RequestParam(required = false) FaqCategory category,
                                @RequestParam(required = false) Integer page,
                                @RequestParam(required = false) Integer size) {
        return service.listActive(category, page, size);
    }
}
