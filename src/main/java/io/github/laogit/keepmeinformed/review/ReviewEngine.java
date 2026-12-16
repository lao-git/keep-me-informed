package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.domain.ReviewEngineType;

/**
 * Produces one structured review for one article.
 */
public interface ReviewEngine {

    ReviewEngineType type();

    /**
     * Reviews the article or throws {@link ReviewEngineException} when no trustworthy
     * verdict can be produced.
     */
    ReviewResult review(ReviewInput input);
}
