package io.github.laogit.keepmeinformed.ingestion;

/**
 * One feed that could not be fetched or parsed in an ingestion run.
 */
public record FeedFailure(String feed, String url, String message) {
}
