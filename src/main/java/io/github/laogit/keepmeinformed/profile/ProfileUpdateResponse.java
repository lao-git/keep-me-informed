package io.github.laogit.keepmeinformed.profile;

import io.github.laogit.keepmeinformed.review.ReviewReport;

/**
 * Profile after an update plus the review pass that kept existing stories consistent
 * with the new interests. {@code review} is all zeros when nothing changed.
 */
public record ProfileUpdateResponse(InterestProfileResponse profile, boolean changed, ReviewReport review) {
}
