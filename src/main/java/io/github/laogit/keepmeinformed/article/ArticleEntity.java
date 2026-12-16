package io.github.laogit.keepmeinformed.article;

import io.github.laogit.keepmeinformed.common.Texts;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.review.ReviewResult;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import org.hibernate.annotations.BatchSize;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A story fetched from a feed together with its current review.
 *
 * <p>The review is a 1:1 dependent snapshot of the article (v1 keeps only the
 * latest review; review history is out of scope). Fields from {@code category}
 * onward are null/empty until a review succeeds.</p>
 */
@Entity
@Table(name = "articles")
public class ArticleEntity {

    public static final int MAX_TITLE_LENGTH = 1000;
    public static final int MAX_URL_LENGTH = 2048;
    public static final int MAX_AUTHOR_LENGTH = 255;
    public static final int MAX_SUMMARY_LENGTH = 4000;
    public static final int MAX_EXTERNAL_ID_LENGTH = 1024;
    public static final int MAX_DEDUPE_KEY_LENGTH = 64;
    public static final int MAX_SUBJECT_LENGTH = 80;
    public static final int MAX_REVIEW_SUMMARY_LENGTH = 2000;
    public static final int MAX_RATIONALE_LENGTH = 1000;
    public static final int MAX_ENGINE_MODEL_LENGTH = 120;
    public static final int MAX_ERROR_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "feed_id", nullable = false)
    private FeedEntity feed;

    @Column(name = "external_id", length = MAX_EXTERNAL_ID_LENGTH)
    private String externalId;

    @Column(name = "dedupe_key", nullable = false, unique = true, length = MAX_DEDUPE_KEY_LENGTH)
    private String dedupeKey;

    @Column(nullable = false, length = MAX_TITLE_LENGTH)
    private String title;

    @Column(nullable = false, length = MAX_URL_LENGTH)
    private String url;

    @Column(length = MAX_AUTHOR_LENGTH)
    private String author;

    @Column(length = MAX_SUMMARY_LENGTH)
    private String summary;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_status", nullable = false, length = 20)
    private ReviewStatus reviewStatus = ReviewStatus.PENDING;

    @Column(name = "review_error", length = MAX_ERROR_LENGTH)
    private String reviewError;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Category category;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "article_subjects", joinColumns = @JoinColumn(name = "article_id"))
    @OrderColumn(name = "subject_order")
    @Column(name = "subject", nullable = false, length = 120)
    @BatchSize(size = 50)
    private List<String> subjects = new ArrayList<>();

    @Column(name = "relevance_score")
    private Integer relevanceScore;

    @Column(name = "impact_score")
    private Integer impactScore;

    @Column(name = "priority_score")
    private Integer priorityScore;

    @Column(name = "review_summary", length = MAX_REVIEW_SUMMARY_LENGTH)
    private String reviewSummary;

    @Column(name = "relevance_rationale", length = MAX_RATIONALE_LENGTH)
    private String relevanceRationale;

    @Column(name = "impact_rationale", length = MAX_RATIONALE_LENGTH)
    private String impactRationale;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private ReviewEngineType engine;

    @Column(length = MAX_ENGINE_MODEL_LENGTH)
    private String model;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    protected ArticleEntity() {
        // for JPA
    }

    private ArticleEntity(FeedEntity feed, String externalId, String dedupeKey, String title, String url,
                          String author, String summary, Instant publishedAt, Instant fetchedAt) {
        this.feed = Objects.requireNonNull(feed, "feed");
        this.dedupeKey = requireDedupeKey(dedupeKey);
        this.title = requireText(title, MAX_TITLE_LENGTH, "title");
        this.url = requireText(url, MAX_URL_LENGTH, "url");
        this.externalId = Texts.truncateNullable(externalId, MAX_EXTERNAL_ID_LENGTH);
        this.author = Texts.truncateNullable(author, MAX_AUTHOR_LENGTH);
        this.summary = Texts.truncateNullable(summary, MAX_SUMMARY_LENGTH);
        this.publishedAt = publishedAt;
        this.fetchedAt = Objects.requireNonNull(fetchedAt, "fetchedAt");
        this.reviewStatus = ReviewStatus.PENDING;
    }

    /**
     * Creates an unreviewed article. Text fields are trimmed and bounded so untrusted
     * feed content cannot break persistence.
     */
    public static ArticleEntity create(FeedEntity feed, String externalId, String dedupeKey, String title, String url,
                                       String author, String summary, Instant publishedAt, Instant fetchedAt) {
        return new ArticleEntity(feed, externalId, dedupeKey, title, url, author, summary, publishedAt, fetchedAt);
    }

    /**
     * Stores a successful review. Must be called with the entity attached to an active
     * persistence context because the subjects collection is replaced.
     */
    public void applyReview(ReviewResult result, Instant now) {
        Objects.requireNonNull(result, "result");
        this.category = result.category();
        this.subjects.clear();
        this.subjects.addAll(result.subjects());
        this.relevanceScore = result.relevance();
        this.impactScore = result.impact();
        this.priorityScore = result.priority();
        this.reviewSummary = result.summary();
        this.relevanceRationale = result.relevanceRationale();
        this.impactRationale = result.impactRationale();
        this.engine = result.engine();
        this.model = result.model();
        this.reviewedAt = Objects.requireNonNull(now, "now");
        this.reviewStatus = ReviewStatus.REVIEWED;
        this.reviewError = null;
    }

    /**
     * Marks an unreviewed article as failed. A previously stored review, if any, is left
     * untouched so a failed re-review never erases good data.
     */
    public void markReviewFailed(String message) {
        this.reviewStatus = ReviewStatus.FAILED;
        this.reviewError = Texts.truncateNullable(message == null || message.isBlank() ? "Review failed" : message, MAX_ERROR_LENGTH);
    }

    /**
     * True when a successful review has been stored. Deliberately does not touch the
     * lazy subjects collection so callers can check it on a detached entity.
     */
    public boolean hasReview() {
        return engine != null && category != null && reviewedAt != null;
    }

    private static String requireDedupeKey(String dedupeKey) {
        String cleaned = Texts.blankToNull(dedupeKey);
        if (cleaned == null || cleaned.length() > MAX_DEDUPE_KEY_LENGTH) {
            throw new IllegalArgumentException("dedupeKey must be between 1 and " + MAX_DEDUPE_KEY_LENGTH + " characters");
        }
        return cleaned;
    }

    private static String requireText(String value, int maxLength, String field) {
        String cleaned = Texts.truncate(value, maxLength);
        if (cleaned == null || cleaned.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return cleaned;
    }

    public Long getId() {
        return id;
    }

    public FeedEntity getFeed() {
        return feed;
    }

    public String getSourceName() {
        return feed == null ? null : feed.getName();
    }

    public String getExternalId() {
        return externalId;
    }

    public String getDedupeKey() {
        return dedupeKey;
    }

    public String getTitle() {
        return title;
    }

    public String getUrl() {
        return url;
    }

    public String getAuthor() {
        return author;
    }

    public String getSummary() {
        return summary;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getFetchedAt() {
        return fetchedAt;
    }

    public ReviewStatus getReviewStatus() {
        return reviewStatus;
    }

    public String getReviewError() {
        return reviewError;
    }

    public Category getCategory() {
        return category;
    }

    public List<String> getSubjects() {
        return List.copyOf(subjects);
    }

    public Integer getRelevanceScore() {
        return relevanceScore;
    }

    public Integer getImpactScore() {
        return impactScore;
    }

    public Integer getPriorityScore() {
        return priorityScore;
    }

    public String getReviewSummary() {
        return reviewSummary;
    }

    public String getRelevanceRationale() {
        return relevanceRationale;
    }

    public String getImpactRationale() {
        return impactRationale;
    }

    public ReviewEngineType getEngine() {
        return engine;
    }

    public String getModel() {
        return model;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }
}
