package io.github.laogit.keepmeinformed.review;

/**
 * Chooses which review engine handles an article and applies the configured hybrid
 * policy (heuristic, LLM, or auto with heuristic fallback).
 */
public interface ReviewRouter {

    /**
     * Produces a review. May throw {@link ReviewEngineException} when the configured
     * engine fails and no fallback applies.
     */
    ReviewResult review(ReviewInput input);
}
