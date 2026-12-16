package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Auto mode against a loopback fake LLM: an LLM failure falls back to the heuristic,
 * the stored engine is HEURISTIC_FALLBACK with a null model, and fallbackUsed counts
 * exactly the fallback reviews.
 */
@SpringBootTest
@ActiveProfiles("test")
class ReviewServiceAutoFallbackIntegrationTest extends ReviewServiceIntegrationSupport {

    private static final FakeLlmServer SERVER = FakeLlmServer.start();
    private static final String API_KEY = "auto-test-key";
    private static final String MODEL = "fake-model";

    @DynamicPropertySource
    static void llmProperties(DynamicPropertyRegistry registry) {
        registry.add("kmi.review.mode", () -> "auto");
        registry.add("kmi.llm.base-url", () -> SERVER.baseUrl("/v1"));
        registry.add("kmi.llm.api-key", () -> API_KEY);
        registry.add("kmi.llm.model", () -> MODEL);
        registry.add("kmi.llm.timeout", () -> "1s");
    }

    @AfterAll
    static void stopFakeServer() {
        SERVER.close();
    }

    @BeforeEach
    void resetState() {
        SERVER.reset();
        SERVER.respond(500, "{\"error\":\"llm unavailable\"}");
        deleteAllArticlesAndFeeds();
    }

    @AfterEach
    void cleanUp() {
        deleteAllArticlesAndFeeds();
        SERVER.reset();
    }

    @Test
    void llmFailureFallsBackToHeuristicAndCountsFallback() {
        ArticleEntity article = createArticle("Artificial intelligence chip breakthrough", "A new chip was announced.");

        ReviewReport report = reviewService.reviewPending();

        assertThat(report).isEqualTo(new ReviewReport(1, 1, 0, 1));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.HEURISTIC_FALLBACK);
            assertThat(stored.getModel()).isNull();
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getSubjects()).containsExactly("artificial intelligence");
            assertThat(stored.getRelevanceScore()).isEqualTo(75);
            assertThat(stored.getImpactScore()).isEqualTo(36);
            assertThat(stored.getPriorityScore()).isEqualTo(56);
            assertThat(stored.getReviewSummary())
                    .startsWith("Heuristic baseline review")
                    .contains("Relevance 75/100");
            assertThat(stored.getRelevanceRationale()).contains("artificial intelligence");
            assertThat(stored.getImpactRationale()).contains("breakthrough (+8)");
            assertThat(stored.getReviewedAt()).isNotNull();
        });
        // The LLM was attempted first, then the heuristic fallback produced the review.
        assertThat(SERVER.requests()).hasSize(1);
        assertThat(SERVER.lastRequest().path()).isEqualTo("/v1/chat/completions");
        assertThat(SERVER.lastRequest().authorization()).isEqualTo("Bearer " + API_KEY);
    }

    @Test
    void fallbackCountOnlyCountsArticlesThatFellBack() {
        ArticleEntity fallback = createArticle("First article", "First excerpt.");
        ArticleEntity llmReviewed = createArticle("Second article", "Second excerpt.");
        SERVER.enqueue(500, "{\"error\":\"boom\"}");
        SERVER.enqueue(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));

        ReviewReport report = reviewService.reviewAll();

        assertThat(report).isEqualTo(new ReviewReport(2, 2, 0, 1));
        withArticle(fallback.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.HEURISTIC_FALLBACK);
            assertThat(stored.getModel()).isNull();
            assertThat(stored.getRelevanceScore()).isEqualTo(0);
        });
        withArticle(llmReviewed.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.LLM);
            assertThat(stored.getModel()).isEqualTo(MODEL);
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getRelevanceScore()).isEqualTo(82);
            assertThat(stored.getImpactScore()).isEqualTo(64);
        });
        assertThat(SERVER.requests()).hasSize(2);
    }

    @Test
    void reReviewAfterLlmFailureReplacesOldLlmReviewWithFallback() {
        SERVER.respond(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));
        ArticleEntity article = createArticle("OpenAI releases new model",
                "The company announced a new model for developers.");
        assertThat(reviewService.reviewPending()).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.LLM);
            assertThat(stored.getModel()).isEqualTo(MODEL);
            assertThat(stored.getRelevanceScore()).isEqualTo(82);
            assertThat(stored.getImpactScore()).isEqualTo(64);
        });

        SERVER.respond(500, "{\"error\":\"llm unavailable\"}");
        ReviewReport reReview = reviewService.reviewAll();

        assertThat(reReview).isEqualTo(new ReviewReport(1, 1, 0, 1));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.HEURISTIC_FALLBACK);
            assertThat(stored.getModel()).isNull();
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            // Heuristic for "OpenAI releases new model": TECH baseline 28, no signals,
            // relevance 75 through the "openai" alias for artificial intelligence.
            assertThat(stored.getRelevanceScore()).isEqualTo(75);
            assertThat(stored.getImpactScore()).isEqualTo(28);
            assertThat(stored.getSubjects()).containsExactly("artificial intelligence", "OpenAI");
            assertThat(stored.getReviewSummary()).startsWith("Heuristic baseline review");
        });
        assertThat(SERVER.requests()).hasSize(2);
    }
}
