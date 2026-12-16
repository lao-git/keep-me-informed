package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.common.Texts;
import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.profile.InterestProfileEntity;
import io.github.laogit.keepmeinformed.profile.InterestProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Runs review passes over stored articles. Two entry points exist:
 * {@link #reviewPending()} (PENDING + FAILED articles, used by the ingestion pipeline)
 * and {@link #reviewAll()} (every article, used after a profile change or a manual
 * re-run).
 *
 * <p>Design notes:</p>
 * <ul>
 *   <li>Passes are serialised with a {@link ReentrantLock} so a profile re-review and a
 *       pipeline refresh cannot interleave and overwrite each other's work.</li>
 *   <li>No database transaction is held while an engine (possibly HTTP) runs. Articles
 *       are read as detached snapshots and each result is applied through the short
 *       transactions of {@link ReviewWriter}.</li>
 *   <li>One bad article never aborts the pass. A {@link ReviewEngineException} or an
 *       unexpected runtime failure is logged with the article id (never with secrets or
 *       article content) and counted as failed; unreviewed articles become FAILED with a
 *       review error, while a previously stored review is kept untouched.</li>
 *   <li>{@code fallbackUsed} counts results whose engine is
 *       {@link ReviewEngineType#HEURISTIC_FALLBACK}, i.e. the router fell back to the
 *       heuristic after an LLM failure in auto mode.</li>
 * </ul>
 */
@Service
public class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);
    private static final List<ReviewStatus> PENDING_OR_FAILED = List.of(ReviewStatus.PENDING, ReviewStatus.FAILED);
    private static final String FALLBACK_ERROR_MESSAGE = "Review failed unexpectedly (internal error).";

    private final ArticleRepository articleRepository;
    private final InterestProfileRepository profileRepository;
    private final KmiProperties properties;
    private final ReviewRouter router;
    private final ReviewWriter writer;
    private final Clock clock;
    private final ReentrantLock runLock = new ReentrantLock();

    public ReviewService(ArticleRepository articleRepository, InterestProfileRepository profileRepository,
                         KmiProperties properties, ReviewRouter router, ReviewWriter writer, Clock clock) {
        this.articleRepository = Objects.requireNonNull(articleRepository, "articleRepository");
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.router = Objects.requireNonNull(router, "router");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Reviews every article currently in PENDING or FAILED status. Failed articles are
     * retried; a previously stored review is never erased by a failed attempt.
     */
    public ReviewReport reviewPending() {
        return run(false);
    }

    /**
     * Re-reviews every stored article against the current interest profile.
     */
    public ReviewReport reviewAll() {
        return run(true);
    }

    private ReviewReport run(boolean allArticles) {
        runLock.lock();
        try {
            List<String> interests = loadInterests();
            List<ArticleSnapshot> snapshots = loadSnapshots(allArticles);
            int attempted = 0;
            int reviewed = 0;
            int failed = 0;
            int fallbackUsed = 0;
            for (ArticleSnapshot snapshot : snapshots) {
                attempted++;
                ReviewInput input = new ReviewInput(
                        snapshot.title(), snapshot.source(), snapshot.url(), snapshot.author(),
                        snapshot.excerpt(), snapshot.publishedAt(), interests);
                try {
                    ReviewResult result = router.review(input);
                    boolean applied = writer.applyReview(snapshot.id(), result, clock.instant());
                    if (!applied) {
                        failed++;
                        log.warn("review_failed articleId={} reason=article_not_found", snapshot.id());
                        continue;
                    }
                    reviewed++;
                    if (result.engine() == ReviewEngineType.HEURISTIC_FALLBACK) {
                        fallbackUsed++;
                    }
                } catch (ReviewEngineException ex) {
                    failed++;
                    String reason = safeReason(ex.getMessage());
                    log.warn("review_failed articleId={} reason={}", snapshot.id(), reason);
                    recordFailure(snapshot.id(), reason);
                } catch (RuntimeException ex) {
                    failed++;
                    log.error("review_failed_unexpected articleId={} error={}", snapshot.id(),
                            ex.getClass().getSimpleName(), ex);
                    recordFailure(snapshot.id(), FALLBACK_ERROR_MESSAGE);
                }
            }
            ReviewReport report = new ReviewReport(attempted, reviewed, failed, fallbackUsed);
            log.info("review_pass_finished scope={} attempted={} reviewed={} failed={} fallbackUsed={}",
                    allArticles ? "all" : "pending", attempted, reviewed, failed, fallbackUsed);
            return report;
        } finally {
            runLock.unlock();
        }
    }

    private List<String> loadInterests() {
        try {
            List<String> stored = profileRepository.findWithInterestsById(InterestProfileEntity.SINGLETON_ID)
                    .map(InterestProfileEntity::getInterests)
                    .orElse(List.of());
            if (!stored.isEmpty()) {
                return stored;
            }
        } catch (RuntimeException ex) {
            log.warn("review_profile_load_failed reason={}", ex.getClass().getSimpleName());
        }
        List<String> fallback = properties.profile() == null || properties.profile().interests() == null
                ? List.of()
                : properties.profile().interests();
        log.info("review_profile_fallback interestCount={}", fallback.size());
        return List.copyOf(fallback);
    }

    private List<ArticleSnapshot> loadSnapshots(boolean allArticles) {
        List<ArticleEntity> articles = allArticles
                ? articleRepository.findAllWithFeed()
                : articleRepository.findByReviewStatusIn(PENDING_OR_FAILED);
        List<ArticleSnapshot> snapshots = new ArrayList<>(articles.size());
        for (ArticleEntity article : articles) {
            snapshots.add(new ArticleSnapshot(
                    article.getId(),
                    article.getTitle(),
                    article.getSourceName(),
                    article.getUrl(),
                    article.getAuthor(),
                    article.getSummary(),
                    article.getPublishedAt()));
        }
        return snapshots;
    }

    private void recordFailure(long articleId, String reason) {
        try {
            writer.markFailed(articleId, reason);
        } catch (RuntimeException ex) {
            log.error("review_failure_record_failed articleId={} error={}", articleId,
                    ex.getClass().getSimpleName(), ex);
        }
    }

    private static String safeReason(String message) {
        if (message == null || message.isBlank()) {
            return "Review failed";
        }
        String singleLine = message.replaceAll("\\s+", " ").trim();
        String bounded = Texts.truncate(singleLine, ArticleEntity.MAX_ERROR_LENGTH);
        return bounded == null || bounded.isEmpty() ? "Review failed" : bounded;
    }

    private record ArticleSnapshot(long id, String title, String source, String url, String author,
                                   String excerpt, Instant publishedAt) {
    }
}
