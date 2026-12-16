package io.github.laogit.keepmeinformed.web;

import java.util.List;

/**
 * Bootstrap information for the dashboard: which engine is active, the category
 * vocabulary and validation limits so the UI does not hard-code them.
 */
public record MetaResponse(ReviewMeta review, List<CategoryOption> categories, Limits limits) {

    public record ReviewMeta(String mode, boolean llmConfigured, String effectiveEngine) {
    }

    public record CategoryOption(String value, String label) {
    }

    public record Limits(int interestsMax, int interestMaxLength, int pageSizeMax, int pageSizeDefault, int filterMaxLength) {
    }
}
