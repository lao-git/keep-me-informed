package io.github.laogit.keepmeinformed.ingestion;

import java.util.List;

/**
 * Outcome of one feed ingestion pass.
 *
 * @param feedsAttempted active feeds considered
 * @param feedsSucceeded feeds fetched and parsed successfully
 * @param feedsFailed    feeds that failed (isolation: other feeds still run)
 * @param itemsFetched   feed entries read from successful feeds
 * @param newArticles    entries persisted as new articles
 * @param failures       per-feed failure details
 */
public record IngestionReport(
        int feedsAttempted,
        int feedsSucceeded,
        int feedsFailed,
        int itemsFetched,
        int newArticles,
        List<FeedFailure> failures
) {

    public IngestionReport {
        failures = failures == null ? List.of() : List.copyOf(failures);
    }

    public static IngestionReport empty() {
        return new IngestionReport(0, 0, 0, 0, 0, List.of());
    }
}
