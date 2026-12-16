package io.github.laogit.keepmeinformed.feed;

/**
 * Body for {@code POST /api/feeds}. The server trims both values and validates them
 * before writing anything.
 */
public record FeedCreateRequest(String name, String url) {
}
