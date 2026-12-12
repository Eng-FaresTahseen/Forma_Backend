package com.ft.forma.controller;

import com.ft.forma.appupdate.AppUpdateService;
import com.ft.forma.dto.AppUpdateDtos.UpdateCheckResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** Any signed-in user (anyRequest().authenticated()). The redirect target is never taken from the request. */
@RestController
@RequestMapping("/api/app-updates")
public class AppUpdateController {

    private final AppUpdateService service;

    public AppUpdateController(AppUpdateService service) {
        this.service = service;
    }

    @GetMapping("/check")
    public ResponseEntity<UpdateCheckResponse> check(@RequestParam String platform,
                                                     @RequestParam Integer currentVersionCode) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.check(platform, currentVersionCode));
    }

    /** 302 to the validated GitHub asset URL. No APK bytes pass through this server. */
    @GetMapping("/download")
    public ResponseEntity<Void> download(@RequestParam String platform,
                                         @RequestParam Integer currentVersionCode) {
        String url = service.resolveDownload(platform, currentVersionCode);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(url))
                .header("Cache-Control", "no-store").build();
    }
}
