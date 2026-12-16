package io.github.laogit.keepmeinformed.review;

/**
 * Outcome of one review pass.
 *
 * @param attempted   articles considered
 * @param reviewed    articles whose review was stored successfully
 * @param failed      articles whose review could not be produced
 * @param fallbackUsed articles reviewed by the heuristic after an LLM failure in auto mode
 */
public record ReviewReport(int attempted, int reviewed, int failed, int fallbackUsed) {

    public static ReviewReport empty() {
        return new ReviewReport(0, 0, 0, 0);
    }
}
