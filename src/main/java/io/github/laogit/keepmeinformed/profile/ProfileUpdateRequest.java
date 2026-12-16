package io.github.laogit.keepmeinformed.profile;

import java.util.List;

/**
 * Body for {@code PUT /api/profile}. Interests are trimmed and deduplicated by the server.
 */
public record ProfileUpdateRequest(List<String> interests) {
}
