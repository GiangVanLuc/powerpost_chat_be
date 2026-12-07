package com.powerpost.mapper;

import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.entity.User;
import com.powerpost.realtime.PresenceService;
import org.springframework.stereotype.Component;

/** Builds the public view of a user, adding live presence when the viewer is allowed to see it. */
@Component
public class UserMapper {

    private final PresenceService presenceService;

    public UserMapper(PresenceService presenceService) {
        this.presenceService = presenceService;
    }

    /** View of a friend: includes presence and last seen. */
    public PublicUserResponse toFriendView(User user) {
        return toPublic(user, true);
    }

    /** View of a non-friend: presence is hidden. */
    public PublicUserResponse toStrangerView(User user) {
        return toPublic(user, false);
    }

    public PublicUserResponse toPublic(User user, boolean showPresence) {
        return new PublicUserResponse(
                user.getId(),
                user.getUsername(),
                user.getDisplayName(),
                user.getBio(),
                user.getAvatarUrl(),
                showPresence ? presenceService.statusOf(user.getId()) : null,
                showPresence ? presenceService.lastSeenOf(user.getId()) : null
        );
    }
}
