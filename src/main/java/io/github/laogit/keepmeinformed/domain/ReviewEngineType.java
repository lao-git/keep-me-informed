package io.github.laogit.keepmeinformed.domain;

/**
 * Which reviewer produced the stored review.
 */
public enum ReviewEngineType {
    HEURISTIC("heuristic", "Heuristic baseline"),
    LLM("llm", "LLM review"),
    HEURISTIC_FALLBACK("heuristic-fallback", "Heuristic fallback");

    private final String apiValue;
    private final String label;

    ReviewEngineType(String apiValue, String label) {
        this.apiValue = apiValue;
        this.label = label;
    }

    public String apiValue() {
        return apiValue;
    }

    public String label() {
        return label;
    }
}
