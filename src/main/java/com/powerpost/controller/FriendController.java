package com.powerpost.controller;

import com.powerpost.dto.request.SendFriendRequestRequest;
import com.powerpost.dto.response.FriendRequestResponse;
import com.powerpost.dto.response.FriendRequestsResponse;
import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.service.FriendService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Friend endpoints. Paths follow frontend/src/services/api.js; /requests/incoming and
 * /requests/outgoing are also offered because the API spec (doc 04) lists them.
 */
@RestController
@RequestMapping(path = "/api/v1/friends", produces = MediaType.APPLICATION_JSON_VALUE)
public class FriendController {

    private final FriendService friendService;

    public FriendController(FriendService friendService) {
        this.friendService = friendService;
    }

    @GetMapping
    public List<PublicUserResponse> listFriends(@AuthenticationPrincipal Jwt jwt) {
        return friendService.listFriends(userId(jwt));
    }

    @GetMapping("/requests")
    public FriendRequestsResponse listRequests(@AuthenticationPrincipal Jwt jwt) {
        return friendService.listRequests(userId(jwt));
    }

    @GetMapping("/requests/incoming")
    public List<FriendRequestResponse> listIncoming(@AuthenticationPrincipal Jwt jwt) {
        return friendService.listRequests(userId(jwt)).incoming();
    }

    @GetMapping("/requests/outgoing")
    public List<FriendRequestResponse> listOutgoing(@AuthenticationPrincipal Jwt jwt) {
        return friendService.listRequests(userId(jwt)).outgoing();
    }

    @PostMapping("/requests")
    public ResponseEntity<FriendRequestResponse> sendRequest(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody SendFriendRequestRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(friendService.sendRequest(userId(jwt), request));
    }

    @PostMapping("/requests/{requestId}/accept")
    public PublicUserResponse accept(@AuthenticationPrincipal Jwt jwt, @PathVariable("requestId") Long requestId) {
        return friendService.accept(userId(jwt), requestId);
    }

    @PostMapping("/requests/{requestId}/reject")
    public ResponseEntity<Void> reject(@AuthenticationPrincipal Jwt jwt, @PathVariable("requestId") Long requestId) {
        friendService.reject(userId(jwt), requestId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{username}")
    public ResponseEntity<Void> unfriend(@AuthenticationPrincipal Jwt jwt, @PathVariable("username") String username) {
        friendService.unfriend(userId(jwt), username);
        return ResponseEntity.noContent().build();
    }

    private Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
