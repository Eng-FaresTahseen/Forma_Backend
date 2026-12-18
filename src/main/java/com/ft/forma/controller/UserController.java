package com.ft.forma.controller;

import com.ft.forma.dto.UserDto;
import com.ft.forma.security.CurrentUser;
import com.ft.forma.service.UserService;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    /** Look someone up by their public ID (shown on their profile), regardless of any crew. */
    @GetMapping("/search")
    public UserDto search(@RequestParam String publicId) {
        return userService.searchByPublicId(CurrentUser.id(), publicId);
    }
}
