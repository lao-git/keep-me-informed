package io.github.laogit.keepmeinformed.article;

import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;

import java.time.Instant;
import java.util.List;

/**
 * Public representation of a reviewed article. {@code summary} is the review summary,
 * not the raw feed excerpt.
 */
public record ArticleResponse(
        Long id,
        Long feedId,
        String title,
        String url,
        String source,
        String author,
        Instant publishedAt,
        Instant fetchedAt,
        String category,
        List<String> subjects,
        int relevance,
        int impact,
        int priority,
        String summary,
        String relevanceRationale,
        String impactRationale,
        String engine,
        String model,
        Instant reviewedAt
) {

    public ArticleResponse {
        subjects = subjects == null ? List.of() : List.copyOf(subjects);
    }

    static ArticleResponse from(ArticleEntity article) {
        Category category = article.getCategory();
        ReviewEngineType engine = article.getEngine();
        return new ArticleResponse(
                article.getId(),
                article.getFeed() == null ? null : article.getFeed().getId(),
                article.getTitle(),
                article.getUrl(),
                article.getSourceName(),
                article.getAuthor(),
                article.getPublishedAt(),
                article.getFetchedAt(),
                category == null ? null : category.name(),
                article.getSubjects(),
                article.getRelevanceScore() == null ? 0 : article.getRelevanceScore(),
                article.getImpactScore() == null ? 0 : article.getImpactScore(),
                article.getPriorityScore() == null ? 0 : article.getPriorityScore(),
                article.getReviewSummary(),
                article.getRelevanceRationale(),
                article.getImpactRationale(),
                engine == null ? null : engine.apiValue(),
                article.getModel(),
                article.getReviewedAt()
        );
    }
}
