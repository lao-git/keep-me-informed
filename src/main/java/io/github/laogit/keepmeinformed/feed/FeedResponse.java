package io.github.laogit.keepmeinformed.feed;

import java.time.Instant;

/**
 * Public representation of a registered feed.
 *
 * <p>{@code lastFetchStatus} is {@code "ok"}, {@code "error"} or {@code null} until the
 * first fetch attempt; the fetch fields stay {@code null} for a feed that was never
 * fetched.</p>
 */
public record FeedResponse(
        Long id,
        String name,
        String url,
        boolean active,
        Instant createdAt,
        Instant lastFetchedAt,
        String lastFetchStatus,
        String lastFetchMessage
) {

    static FeedResponse from(FeedEntity feed) {
        FetchStatus status = feed.getLastFetchStatus();
        return new FeedResponse(
                feed.getId(),
                feed.getName(),
                feed.getUrl(),
                feed.isActive(),
                feed.getCreatedAt(),
                feed.getLastFetchedAt(),
                status == null ? null : status.apiValue(),
                feed.getLastFetchMessage());
    }
}
