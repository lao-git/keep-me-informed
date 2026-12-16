package io.github.laogit.keepmeinformed.feed;

/**
 * Outcome of the most recent fetch attempt for a feed.
 */
public enum FetchStatus {
    OK("ok"),
    ERROR("error");

    private final String apiValue;

    FetchStatus(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }
}
