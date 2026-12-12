package com.ft.forma.controller;

import com.ft.forma.dto.RedemptionCodeDtos.RedeemRequest;
import com.ft.forma.dto.RedemptionCodeDtos.RedeemResponse;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.RedemptionCodeService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Redeem a one-time Forma Pro code. The user is ALWAYS CurrentUser.id(); the body holds only the code. */
@RestController
@RequestMapping("/api/redemption-codes")
public class RedemptionCodeController {

    private final RedemptionCodeService service;

    public RedemptionCodeController(RedemptionCodeService service) {
        this.service = service;
    }

    @PostMapping("/redeem")
    public ResponseEntity<RedeemResponse> redeem(@Valid @RequestBody RedeemRequest body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.redeem(CurrentUser.id(), body.code()));
    }
}
