package io.github.laogit.keepmeinformed.profile;

import java.time.Instant;
import java.util.List;

public record InterestProfileResponse(List<String> interests, Instant updatedAt) {

    public InterestProfileResponse {
        interests = interests == null ? List.of() : List.copyOf(interests);
    }

    static InterestProfileResponse from(InterestProfileEntity profile) {
        return new InterestProfileResponse(profile.getInterests(), profile.getUpdatedAt());
    }
}
