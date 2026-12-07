package com.powerpost.controller;

import com.powerpost.dto.request.UpdateProfileRequest;
import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.dto.response.UserResponse;
import com.powerpost.dto.response.UserSearchResult;
import com.powerpost.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping(path = "/api/v1/users", produces = MediaType.APPLICATION_JSON_VALUE)
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    public UserResponse getMe(@AuthenticationPrincipal Jwt jwt) {
        return userService.getMe(userId(jwt));
    }

    @PatchMapping("/me")
    public UserResponse patchMe(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        return userService.updateMe(userId(jwt), request);
    }

    // PUT is kept for the current frontend client, which uses PUT for profile updates.
    @PutMapping("/me")
    public UserResponse putMe(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateProfileRequest request
    ) {
        return userService.updateMe(userId(jwt), request);
    }

    @GetMapping("/search")
    public List<UserSearchResult> search(@AuthenticationPrincipal Jwt jwt, @RequestParam(name = "q", defaultValue = "") String q) {
        return userService.search(userId(jwt), q);
    }

    @GetMapping("/{id}")
    public PublicUserResponse getUser(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") Long id) {
        return userService.getPublicUser(userId(jwt), id);
    }

    private Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
