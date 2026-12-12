package com.ft.forma.controller;

import com.ft.forma.appupdate.AppUpdateSyncService;
import com.ft.forma.dto.AppUpdateDtos.SyncReleaseRequest;
import com.ft.forma.dto.AppUpdateDtos.SyncResult;
import com.ft.forma.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Release sync. ADMIN-only through SecurityConfig (/api/admin/**); the service re-checks the DB role. */
@RestController
@RequestMapping("/api/admin/app-updates")
public class AdminAppUpdateController {

    private final AppUpdateSyncService service;

    public AdminAppUpdateController(AppUpdateSyncService service) {
        this.service = service;
    }

    /** 201 when a new release row was created, 200 when the existing row of the same release was refreshed. */
    @PostMapping("/sync")
    public ResponseEntity<SyncResult> sync(@Valid @RequestBody SyncReleaseRequest body) {
        SyncResult result = service.sync(CurrentUser.id(), body);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .header("Cache-Control", "no-store").body(result);
    }
}
