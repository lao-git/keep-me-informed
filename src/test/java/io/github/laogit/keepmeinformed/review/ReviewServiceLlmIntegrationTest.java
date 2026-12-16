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
import tools.jackson.databind.JsonNode;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Review pipeline in LLM-only mode against a loopback fake OpenAI-compatible endpoint.
 * Failures are reported as failed reviews; there is no fallback in this mode.
 */
@SpringBootTest
@ActiveProfiles("test")
class ReviewServiceLlmIntegrationTest extends ReviewServiceIntegrationSupport {

    private static final FakeLlmServer SERVER = FakeLlmServer.start();
    private static final String API_KEY = "integration-test-key";
    private static final String MODEL = "fake-model";

    @DynamicPropertySource
    static void llmProperties(DynamicPropertyRegistry registry) {
        registry.add("kmi.review.mode", () -> "llm");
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
        SERVER.respond(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));
        deleteAllArticlesAndFeeds();
    }

    @AfterEach
    void cleanUp() {
        deleteAllArticlesAndFeeds();
        SERVER.reset();
    }

    @Test
    void llmReviewIsPersistedWithEngineModelAndPromptInputs() {
        ArticleEntity article = createArticle("OpenAI releases new model",
                "The company announced a new model for developers.");

        ReviewReport report = reviewService.reviewPending();

        assertThat(report).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getSubjects()).containsExactly("Artificial intelligence", "OpenAI");
            assertThat(stored.getRelevanceScore()).isEqualTo(82);
            assertThat(stored.getImpactScore()).isEqualTo(64);
            assertThat(stored.getPriorityScore()).isEqualTo(73);
            assertThat(stored.getReviewSummary()).isEqualTo("A new model was announced.");
            assertThat(stored.getRelevanceRationale()).contains("artificial intelligence");
            assertThat(stored.getImpactRationale()).contains("technology sector");
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.LLM);
            assertThat(stored.getModel()).isEqualTo(MODEL);
            assertThat(stored.getReviewedAt()).isNotNull();
        });

        assertThat(SERVER.requests()).hasSize(1);
        FakeLlmServer.RecordedRequest request = SERVER.lastRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/chat/completions");
        assertThat(request.authorization()).isEqualTo("Bearer " + API_KEY);
        JsonNode body = ReviewTestFixtures.mapper().readTree(request.body());
        assertThat(body.get("model").stringValue()).isEqualTo(MODEL);
        String userPrompt = body.get("messages").get(1).get("content").stringValue();
        assertThat(userPrompt)
                .contains("Title: OpenAI releases new model")
                .contains("Source: Test Feed")
                .contains("Published (UTC): 2026-04-01T09:00:00Z")
                .contains("The company announced a new model for developers.")
                .contains("- artificial intelligence")
                .contains("- world affairs");
    }

    @Test
    void failedLlmReviewMarksUnreviewedArticleFailedWithReviewError() {
        SERVER.respond(500, "{\"error\":\"upstream down SECRET_BODY\"}");
        ArticleEntity article = createArticle("Artificial intelligence chip breakthrough", "A new chip was announced.");

        ReviewReport report = reviewService.reviewPending();

        assertThat(report).isEqualTo(new ReviewReport(1, 0, 1, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.FAILED);
            assertThat(stored.getReviewError())
                    .isNotBlank()
                    .contains("HTTP 500")
                    .doesNotContain("SECRET_BODY")
                    .doesNotContain(API_KEY);
            assertThat(stored.getCategory()).isNull();
            assertThat(stored.getSubjects()).isEmpty();
            assertThat(stored.getRelevanceScore()).isNull();
            assertThat(stored.getImpactScore()).isNull();
            assertThat(stored.getPriorityScore()).isNull();
            assertThat(stored.getReviewSummary()).isNull();
            assertThat(stored.getRelevanceRationale()).isNull();
            assertThat(stored.getImpactRationale()).isNull();
            assertThat(stored.getEngine()).isNull();
            assertThat(stored.getModel()).isNull();
            assertThat(stored.getReviewedAt()).isNull();
        });
        assertThat(SERVER.requests()).hasSize(1);
    }

    @Test
    void failedArticleIsRetriedOnTheNextPass() {
        SERVER.respond(500, "{\"error\":\"temporary outage\"}");
        ArticleEntity article = createArticle("Artificial intelligence chip breakthrough", "A new chip was announced.");

        assertThat(reviewService.reviewPending()).isEqualTo(new ReviewReport(1, 0, 1, 0));
        withArticle(article.getId(), stored -> assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.FAILED));

        SERVER.respond(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));
        ReviewReport retry = reviewService.reviewPending();

        assertThat(retry).isEqualTo(new ReviewReport(1, 1, 0, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.LLM);
            assertThat(stored.getModel()).isEqualTo(MODEL);
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getRelevanceScore()).isEqualTo(82);
        });
        assertThat(SERVER.requests()).hasSize(2);
    }

    @Test
    void previouslyReviewedArticleKeepsOldReviewWhenReReviewFails() {
        ArticleEntity article = createArticle("OpenAI releases new model",
                "The company announced a new model for developers.");
        assertThat(reviewService.reviewPending()).isEqualTo(new ReviewReport(1, 1, 0, 0));
        Instant oldReviewedAt = tx.execute(status -> articleRepository.findById(article.getId()).orElseThrow().getReviewedAt());
        assertThat(oldReviewedAt).isNotNull();

        SERVER.respond(500, "{\"error\":\"upstream down\"}");
        ReviewReport reReview = reviewService.reviewAll();

        assertThat(reReview).isEqualTo(new ReviewReport(1, 0, 1, 0));
        withArticle(article.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getSubjects()).containsExactly("Artificial intelligence", "OpenAI");
            assertThat(stored.getRelevanceScore()).isEqualTo(82);
            assertThat(stored.getImpactScore()).isEqualTo(64);
            assertThat(stored.getPriorityScore()).isEqualTo(73);
            assertThat(stored.getReviewSummary()).isEqualTo("A new model was announced.");
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.LLM);
            assertThat(stored.getModel()).isEqualTo(MODEL);
            assertThat(stored.getReviewedAt()).isEqualTo(oldReviewedAt);
        });
        assertThat(SERVER.requests()).hasSize(2);
    }

    @Test
    void oneFailingArticleDoesNotAbortThePass() {
        ArticleEntity failing = createArticle("First article", "First excerpt.");
        ArticleEntity succeeding = createArticle("Second article", "Second excerpt.");
        SERVER.enqueue(500, "{\"error\":\"boom\"}");
        SERVER.enqueue(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));

        ReviewReport report = reviewService.reviewAll();

        assertThat(report).isEqualTo(new ReviewReport(2, 1, 1, 0));
        withArticle(failing.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.FAILED);
            assertThat(stored.getReviewError()).contains("HTTP 500");
            assertThat(stored.getEngine()).isNull();
        });
        withArticle(succeeding.getId(), stored -> {
            assertThat(stored.getReviewStatus()).isEqualTo(ReviewStatus.REVIEWED);
            assertThat(stored.getReviewError()).isNull();
            assertThat(stored.getEngine()).isEqualTo(ReviewEngineType.LLM);
            assertThat(stored.getModel()).isEqualTo(MODEL);
            assertThat(stored.getCategory()).isEqualTo(Category.TECHNOLOGY);
            assertThat(stored.getRelevanceScore()).isEqualTo(82);
            assertThat(stored.getSubjects()).containsExactly("Artificial intelligence", "OpenAI");
        });
        assertThat(SERVER.requests()).hasSize(2);
    }

    @Test
    void reviewAllIsSafeWithZeroArticles() {
        ReviewReport all = reviewService.reviewAll();
        ReviewReport pending = reviewService.reviewPending();

        assertThat(all).isEqualTo(new ReviewReport(0, 0, 0, 0));
        assertThat(pending).isEqualTo(new ReviewReport(0, 0, 0, 0));
        assertThat(SERVER.requests()).isEmpty();
    }
}
