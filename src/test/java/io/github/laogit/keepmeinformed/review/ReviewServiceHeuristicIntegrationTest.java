package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.feed.FeedRepository;
import io.github.laogit.keepmeinformed.profile.InterestProfileEntity;
import io.github.laogit.keepmeinformed.profile.InterestProfileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end review pass with the default test configuration: mode auto and no LLM
 * configured, so the deterministic heuristic engine reviews the articles.
 */
@SpringBootTest(properties = "kmi.ingestion.max-items-per-feed=24")
@ActiveProfiles("test")
class ReviewServiceHeuristicIntegrationTest {

    // The harmless max-items override gives this class its own Spring context and its
    // own random in-memory H2 database, so rows left behind by unrelated test classes
    // that share the default test context can never change review pass counts.

    private static final Instant NOW = Instant.parse("2026-04-01T10:00:00Z");

    @Autowired
    private ReviewService reviewService;
    @Autowired
    private ArticleRepository articleRepository;
    @Autowired
    private FeedRepository feedRepository;
    @Autowired
    private InterestProfileRepository profileRepository;
    @Autowired
    private KmiProperties properties;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate tx;
    private final List<Long> createdArticleIds = new ArrayList<>();
    private final List<Long> createdFeedIds = new ArrayList<>();
    private List<String> originalInterests;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        originalInterests = tx.execute(status -> profileRepository.findWithInterestsById(InterestProfileEntity.SINGLETON_ID)
                .map(InterestProfileEntity::getInterests)
                .orElseGet(() -> List.copyOf(properties.profile().interests())));
    }

    @AfterEach
    void tearDown() {
        deleteCreatedRows();
        setInterests(originalInterests);
    }

    @Test
    void pendingArticleIsReviewedByHeuristicAndFieldsArePersisted() {
        ArticleEntity article = createArticle("Artificial intelligence chip breakthrough", "A new chip was announced.");
        Instant before = Instant.now();

        ReviewReport report = reviewService.reviewPending();

        assertThat(report).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getSubjects()).containsExactly("artificial intelligence");
            assertThat(stored.getRelevanceScore()).isEqualTo(75);
            assertThat(stored.getImpactScore()).isEqualTo(36);
            assertThat(stored.getPriorityScore()).isEqualTo(56);
            assertThat(stored.getReviewSummary())
                    .startsWith("Heuristic baseline review")
                    .contains("Category Technology")
                    .contains("Relevance 75/100")
                    .contains("Impact 36/100");
            assertThat(stored.getRelevanceRationale())
                    .contains("Matched interests: artificial intelligence (fit 1.00)")
                    .contains("Missing interests: world affairs");
            assertThat(stored.getImpactRationale()).contains("category baseline 28 (Technology)").contains("breakthrough (+8)");
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.HEURISTIC);
            assertThat(stored.getModel()).isNull();
            assertThat(stored.getReviewedAt()).isNotNull().isAfterOrEqualTo(before);
        });
    }

    @Test
    void failedArticleIsIncludedInReviewPendingAndReviewed() {
        ArticleEntity article = createArticle("Artificial intelligence chip breakthrough", "A new chip was announced.");
        markArticleFailed(article.getId());
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.FAILED);
            assertThat(stored.getReviewError()).isEqualTo("seed failure");
        });

        ReviewReport report = reviewService.reviewPending();

        assertThat(report).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.HEURISTIC);
            assertThat(stored.getRelevanceScore()).isEqualTo(75);
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
        });
    }

    @Test
    void reviewAllAndReviewPendingAreSafeWithZeroArticles() {
        ReviewReport all = reviewService.reviewAll();
        ReviewReport pending = reviewService.reviewPending();

        assertThat(all).isEqualTo(ReviewReport.empty());
        assertThat(pending).isEqualTo(ReviewReport.empty());
        assertThat(all).isEqualTo(new ReviewReport(0, 0, 0, 0));
        assertThat(pending).isEqualTo(new ReviewReport(0, 0, 0, 0));
    }

    @Test
    void reviewAllReReviewsUsingTheUpdatedProfile() {
        ArticleEntity article = createArticle("Artificial intelligence chip breakthrough", "A new chip was announced.");

        ReviewReport firstPass = reviewService.reviewAll();
        assertThat(firstPass).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getRelevanceScore()).isEqualTo(75);
            assertThat(stored.getSubjects()).containsExactly("artificial intelligence");
            assertThat(stored.getPriorityScore()).isEqualTo(56);
        });

        setInterests(List.of("sports", "music"));
        ReviewReport secondPass = reviewService.reviewAll();

        assertThat(secondPass).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getRelevanceScore()).isZero();
            assertThat(stored.getImpactScore()).isEqualTo(36);
            assertThat(stored.getPriorityScore()).isEqualTo(18);
            assertThat(stored.getSubjects()).containsExactly("Technology");
            assertThat(stored.getReviewSummary()).contains("no profile interest matched");
            assertThat(stored.getRelevanceRationale())
                    .contains("Missing interests: sports, music")
                    .contains("= 0");
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.HEURISTIC);
            assertThat(stored.getModel()).isNull();
        });
    }

    // ------------------------------------------------------------------ helpers

    private ArticleEntity createArticle(String title, String excerpt) {
        String token = UUID.randomUUID().toString();
        return tx.execute(status -> {
            FeedEntity feed = feedRepository.save(FeedEntity.create(
                    "Test Feed", "https://example.test/feed-" + token + ".xml", NOW));
            createdFeedIds.add(feed.getId());
            ArticleEntity article = articleRepository.save(ArticleEntity.create(
                    feed, "ext-" + token, "dedupe-" + token, title,
                    "https://example.test/articles/" + token, "Reporter", excerpt,
                    NOW.minusSeconds(3600), NOW));
            createdArticleIds.add(article.getId());
            return article;
        });
    }

    private void markArticleFailed(long articleId) {
        tx.executeWithoutResult(status -> articleRepository.findById(articleId).orElseThrow()
                .markReviewFailed("seed failure"));
    }

    private void withArticle(long articleId, Consumer<ArticleEntity> assertions) {
        tx.executeWithoutResult(status -> assertions.accept(articleRepository.findById(articleId).orElseThrow()));
    }

    private void setInterests(List<String> interests) {
        if (interests == null) {
            return;
        }
        List<String> copy = List.copyOf(interests);
        tx.executeWithoutResult(status -> {
            InterestProfileEntity profile = profileRepository.findWithInterestsById(InterestProfileEntity.SINGLETON_ID)
                    .orElse(null);
            if (profile == null) {
                profileRepository.save(InterestProfileEntity.create(copy, NOW));
            } else if (!profile.getInterests().equals(copy)) {
                profile.updateInterests(copy, NOW);
            }
        });
    }

    private void deleteCreatedRows() {
        if (createdArticleIds.isEmpty() && createdFeedIds.isEmpty()) {
            return;
        }
        tx.executeWithoutResult(status -> {
            if (!createdArticleIds.isEmpty()) {
                articleRepository.deleteAllById(createdArticleIds);
                articleRepository.flush();
            }
            if (!createdFeedIds.isEmpty()) {
                feedRepository.deleteAllById(createdFeedIds);
            }
        });
        createdArticleIds.clear();
        createdFeedIds.clear();
    }
}
