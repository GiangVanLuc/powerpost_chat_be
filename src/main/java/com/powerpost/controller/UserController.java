package com.powerpost.controller;

import com.powerpost.dto.request.UpdateProfileRequest;
import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.dto.response.UserResponse;
import com.powerpost.dto.response.UserSearchResult;
import com.powerpost.service.AvatarService;
import com.powerpost.service.UserService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.multipart.MultipartFile;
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
    private final AvatarService avatarService;

    public UserController(UserService userService, AvatarService avatarService) {
        this.userService = userService;
        this.avatarService = avatarService;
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

    /** Multipart upload, field "file". Returns the updated user with its new avatarUrl. */
    @PostMapping(path = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserResponse uploadAvatar(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file) {
        return avatarService.upload(userId(jwt), file);
    }

    @DeleteMapping("/me/avatar")
    public UserResponse removeAvatar(@AuthenticationPrincipal Jwt jwt) {
        return avatarService.remove(userId(jwt));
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
