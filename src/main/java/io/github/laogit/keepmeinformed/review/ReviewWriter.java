package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Short, transaction-scoped writes for the review pipeline. This lives in its own bean
 * so {@link ReviewService} never holds a database transaction while an engine or HTTP
 * call is in flight.
 *
 * <p>{@code applyReview} mutates the lazy {@code subjects} element collection, so it
 * must run against a managed {@link ArticleEntity} inside an active transaction. The
 * failure path deliberately refuses to overwrite an existing review.</p>
 */
@Component
public class ReviewWriter {

    private final ArticleRepository articleRepository;

    public ReviewWriter(ArticleRepository articleRepository) {
        this.articleRepository = Objects.requireNonNull(articleRepository, "articleRepository");
    }

    /**
     * Stores a successful review. Returns false when the article no longer exists.
     */
    @Transactional
    public boolean applyReview(long articleId, ReviewResult result, Instant now) {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(now, "now");
        Optional<ArticleEntity> found = articleRepository.findById(articleId);
        if (found.isEmpty()) {
            return false;
        }
        found.get().applyReview(result, now);
        return true;
    }

    /**
     * Marks an unreviewed article as failed. If a review was already stored (the article
     * is being re-reviewed), the existing review is left untouched.
     */
    @Transactional
    public void markFailed(long articleId, String message) {
        articleRepository.findById(articleId).ifPresent(article -> {
            if (article.hasReview() || article.getEngine() != null) {
                return;
            }
            article.markReviewFailed(message);
        });
    }
}
