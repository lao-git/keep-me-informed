package io.github.laogit.keepmeinformed.feed;

import java.util.List;

/**
 * Response body for {@code GET /api/feeds}: feeds ordered by id ascending.
 */
public record FeedListResponse(List<FeedResponse> feeds) {

    public FeedListResponse {
        feeds = feeds == null ? List.of() : List.copyOf(feeds);
    }
}
