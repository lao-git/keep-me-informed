package io.github.laogit.keepmeinformed.ingestion;

import java.time.Instant;

/**
 * One feed entry after parsing and HTML cleanup, before dedupe and persistence.
 *
 * <p>{@code url} is the trimmed article link as published (tracking parameters are
 * kept because the reader follows it); {@code title}, {@code author} and
 * {@code summary} are plain text; {@code publishedAt} falls back to the entry's
 * updated time when no published time is present.</p>
 */
public record ParsedFeedItem(
        String title,
        String url,
        String externalId,
        String author,
        String summary,
        Instant publishedAt
) {
}
