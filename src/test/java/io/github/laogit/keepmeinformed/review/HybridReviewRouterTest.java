package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HybridReviewRouterTest {

    private static final JsonMapper MAPPER = ReviewTestFixtures.mapper();
    private static final ReviewInput INPUT = ReviewTestFixtures.input(
            "Artificial intelligence chip breakthrough", "A new chip was announced.");

    private FakeLlmServer server;

    @BeforeEach
    void startServer() {
        server = FakeLlmServer.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.close();
        }
    }

    private LlmReviewEngine llmEngine(KmiProperties properties) {
        return new LlmReviewEngine(properties, MAPPER);
    }

    private KmiProperties llmConfigured(KmiProperties.Review.Mode mode) {
        return ReviewTestFixtures.properties(mode, server.baseUrl("/v1"), ReviewTestFixtures.API_KEY,
                ReviewTestFixtures.MODEL, Duration.ofSeconds(2));
    }

    private KmiProperties llmUnconfigured(KmiProperties.Review.Mode mode) {
        return ReviewTestFixtures.properties(mode, "", "", "", Duration.ofSeconds(2));
    }

    // -------------------------------------------------------------- heuristic

    @Test
    void heuristicModeAlwaysUsesHeuristicEvenWhenLlmIsConfigured() {
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        LlmReviewEngine llm = spy(llmEngine(llmConfigured(KmiProperties.Review.Mode.HEURISTIC)));
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llm, llmConfigured(KmiProperties.Review.Mode.HEURISTIC));

        ReviewResult result = router.review(INPUT);

        assertThat(result.engine()).isEqualTo(ReviewEngineType.HEURISTIC);
        assertThat(result.model()).isNull();
        assertThat(result.category()).isEqualTo(Category.TECHNOLOGY);
        verify(heuristic).review(INPUT);
        verify(llm, never()).review(any());
        assertThat(server.requests()).isEmpty();
        assertThat(router.mode()).isEqualTo(KmiProperties.Review.Mode.HEURISTIC);
    }

    // -------------------------------------------------------------------- LLM

    @Test
    void llmModeUsesLlmAndRecordsEngineAndModel() {
        server.respond(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llmEngine(llmConfigured(KmiProperties.Review.Mode.LLM)),
                llmConfigured(KmiProperties.Review.Mode.LLM));

        ReviewResult result = router.review(INPUT);

        assertThat(result.engine()).isEqualTo(ReviewEngineType.LLM);
        assertThat(result.model()).isEqualTo(ReviewTestFixtures.MODEL);
        assertThat(result.relevance()).isEqualTo(82);
        assertThat(result.impact()).isEqualTo(64);
        verify(heuristic, never()).review(any());
        assertThat(server.requests()).hasSize(1);
    }

    @Test
    void llmModeFailsFastAtConstructionWhenLlmIsNotConfigured() {
        HeuristicReviewEngine heuristic = new HeuristicReviewEngine();
        for (KmiProperties properties : new KmiProperties[]{
                ReviewTestFixtures.properties(KmiProperties.Review.Mode.LLM, "", "", "", Duration.ofSeconds(2)),
                ReviewTestFixtures.properties(KmiProperties.Review.Mode.LLM, server.baseUrl("/v1"), "", "", Duration.ofSeconds(2)),
                ReviewTestFixtures.properties(KmiProperties.Review.Mode.LLM, "   ", "", ReviewTestFixtures.MODEL, Duration.ofSeconds(2)),
                ReviewTestFixtures.properties(KmiProperties.Review.Mode.LLM, "", "", ReviewTestFixtures.MODEL, Duration.ofSeconds(2))}) {
            assertThatThrownBy(() -> new HybridReviewRouter(heuristic, llmEngine(properties), properties))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("kmi.review.mode=llm")
                    .hasMessageContaining("kmi.llm.base-url")
                    .hasMessageContaining("kmi.llm.model");
        }
        // An API key is optional, so base URL + model is enough to construct.
        KmiProperties noKey = ReviewTestFixtures.properties(KmiProperties.Review.Mode.LLM, server.baseUrl("/v1"),
                "", ReviewTestFixtures.MODEL, Duration.ofSeconds(2));
        assertThat(new HybridReviewRouter(heuristic, llmEngine(noKey), noKey).mode())
                .isEqualTo(KmiProperties.Review.Mode.LLM);
    }

    @Test
    void springStartupFailsFastWhenLlmModeHasNoLlmConfiguration() {
        KmiProperties properties = ReviewTestFixtures.properties(KmiProperties.Review.Mode.LLM, "", "", "",
                Duration.ofSeconds(2));
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(KmiProperties.class, () -> properties);
            context.registerBean(JsonMapper.class, () -> MAPPER);
            context.registerBean(HeuristicReviewEngine.class);
            context.registerBean(LlmReviewEngine.class);
            context.registerBean(HybridReviewRouter.class);

            Throwable thrown = catchThrowable(context::refresh);

            assertThat(thrown).isInstanceOf(BeanCreationException.class);
            Throwable root = thrown;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertThat(root)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("kmi.review.mode=llm")
                    .hasMessageContaining("kmi.llm.base-url");
        }
    }

    @Test
    void llmModePropagatesReviewFailureWithoutFallingBack() {
        server.respond(500, "{\"error\":\"boom\"}");
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llmEngine(llmConfigured(KmiProperties.Review.Mode.LLM)),
                llmConfigured(KmiProperties.Review.Mode.LLM));

        assertThatThrownBy(() -> router.review(INPUT))
                .isInstanceOf(ReviewEngineException.class)
                .hasMessageContaining("HTTP 500");

        verify(heuristic, never()).review(any());
        assertThat(server.requests()).hasSize(1);
    }

    // ------------------------------------------------------------------- AUTO

    @Test
    void autoModeUsesLlmWhenConfigured() {
        server.respond(200, ReviewTestFixtures.completion(ReviewTestFixtures.validContent()));
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llmEngine(llmConfigured(KmiProperties.Review.Mode.AUTO)),
                llmConfigured(KmiProperties.Review.Mode.AUTO));

        ReviewResult result = router.review(INPUT);

        assertThat(result.engine()).isEqualTo(ReviewEngineType.LLM);
        assertThat(result.model()).isEqualTo(ReviewTestFixtures.MODEL);
        assertThat(result.relevance()).isEqualTo(82);
        verify(heuristic, never()).review(any());
        assertThat(server.requests()).hasSize(1);
    }

    @Test
    void autoModeFallsBackToHeuristicAndRelabelsTheResult() {
        server.respond(500, "{\"error\":\"boom\"}");
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llmEngine(llmConfigured(KmiProperties.Review.Mode.AUTO)),
                llmConfigured(KmiProperties.Review.Mode.AUTO));

        ReviewResult result = router.review(INPUT);

        ReviewResult expectedHeuristic = new HeuristicReviewEngine().review(INPUT);
        assertThat(result).isEqualTo(expectedHeuristic.withEngine(ReviewEngineType.HEURISTIC_FALLBACK, null));
        assertThat(result.engine()).isEqualTo(ReviewEngineType.HEURISTIC_FALLBACK);
        assertThat(result.model()).isNull();
        assertThat(result.category()).isEqualTo(Category.TECHNOLOGY);
        assertThat(result.relevance()).isEqualTo(expectedHeuristic.relevance());
        assertThat(result.impact()).isEqualTo(expectedHeuristic.impact());
        assertThat(result.summary()).isEqualTo(expectedHeuristic.summary());
        verify(heuristic).review(INPUT);
        assertThat(server.requests()).hasSize(1);
    }

    @Test
    void autoModeUsesHeuristicDirectlyWhenLlmIsNotConfigured() {
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        KmiProperties properties = llmUnconfigured(KmiProperties.Review.Mode.AUTO);
        LlmReviewEngine llm = spy(llmEngine(properties));
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llm, properties);

        ReviewResult result = router.review(INPUT);

        assertThat(result.engine()).isEqualTo(ReviewEngineType.HEURISTIC);
        assertThat(result.model()).isNull();
        assertThat(result).isEqualTo(new HeuristicReviewEngine().review(INPUT));
        verify(heuristic).review(INPUT);
        verify(llm, never()).review(any());
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void autoModeOnlyFallsBackOnReviewEngineException() {
        LlmReviewEngine llm = mock(LlmReviewEngine.class);
        when(llm.isConfigured()).thenReturn(true);
        when(llm.review(any())).thenThrow(new IllegalStateException("unexpected bug"));
        HeuristicReviewEngine heuristic = spy(new HeuristicReviewEngine());
        HybridReviewRouter router = new HybridReviewRouter(heuristic, llm,
                ReviewTestFixtures.properties(KmiProperties.Review.Mode.AUTO, server.baseUrl("/v1"),
                        ReviewTestFixtures.API_KEY, ReviewTestFixtures.MODEL, Duration.ofSeconds(2)));

        assertThatThrownBy(() -> router.review(INPUT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("unexpected bug");
        verify(heuristic, never()).review(any());
    }
}
