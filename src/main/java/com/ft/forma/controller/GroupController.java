package com.ft.forma.controller;

import com.ft.forma.dto.GroupDtos.*;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.GroupService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/groups")
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    @GetMapping("/mine")
    public List<CrewDto> mine() {
        return groupService.mine(CurrentUser.id());
    }

    @PostMapping
    public ResponseEntity<CrewDto> create(@Valid @RequestBody CreateCrewRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(groupService.create(CurrentUser.id(), request.name()));
    }

    @PostMapping("/join")
    public CrewDto join(@Valid @RequestBody JoinRequest request) {
        return groupService.join(CurrentUser.id(), request.joinCode());
    }

    @PostMapping("/{id}/leave")
    public ResponseEntity<Void> leave(@PathVariable UUID id) {
        groupService.leave(CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/search-user")
    public UserSearchDto searchUser(@PathVariable UUID id, @RequestParam String publicId) {
        return groupService.searchUser(CurrentUser.id(), id, publicId);
    }

    @GetMapping("/{id}/leaderboard")
    public LeaderboardDto leaderboard(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "week") String range
    ) {
        return groupService.leaderboard(CurrentUser.id(), id, range);
    }
}
