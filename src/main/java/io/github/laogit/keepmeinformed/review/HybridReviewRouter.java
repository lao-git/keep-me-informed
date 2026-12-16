package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * Applies {@code kmi.review.mode}:
 *
 * <ul>
 *   <li>{@code HEURISTIC}: always uses the deterministic heuristic engine.</li>
 *   <li>{@code LLM}: uses the configured LLM engine only. Missing configuration fails
 *       fast at construction (which aborts application startup) and review failures
 *       propagate as {@link ReviewEngineException}; there is no silent fallback.</li>
 *   <li>{@code AUTO}: uses the LLM when both base URL and model are configured and
 *       falls back to the heuristic on any {@link ReviewEngineException}. The fallback
 *       result is re-labelled {@link ReviewEngineType#HEURISTIC_FALLBACK} with a null
 *       model so every stored review records how it was produced. When the LLM is not
 *       configured, the heuristic runs directly and is labelled HEURISTIC.</li>
 * </ul>
 */
@Service
public class HybridReviewRouter implements ReviewRouter {

    private static final Logger log = LoggerFactory.getLogger(HybridReviewRouter.class);

    private final HeuristicReviewEngine heuristicEngine;
    private final LlmReviewEngine llmEngine;
    private final KmiProperties.Review.Mode mode;
    private final boolean llmConfigured;

    public HybridReviewRouter(HeuristicReviewEngine heuristicEngine, LlmReviewEngine llmEngine,
                              KmiProperties properties) {
        this.heuristicEngine = Objects.requireNonNull(heuristicEngine, "heuristicEngine");
        this.llmEngine = Objects.requireNonNull(llmEngine, "llmEngine");
        Objects.requireNonNull(properties, "properties");
        KmiProperties.Review review = Objects.requireNonNull(properties.review(), "properties.review");
        this.mode = Objects.requireNonNull(review.mode(), "kmi.review.mode");
        this.llmConfigured = llmEngine.isConfigured();
        if (this.mode == KmiProperties.Review.Mode.LLM && !this.llmConfigured) {
            throw new IllegalStateException(
                    "kmi.review.mode=llm requires kmi.llm.base-url and kmi.llm.model to be configured");
        }
    }

    public KmiProperties.Review.Mode mode() {
        return mode;
    }

    @Override
    public ReviewResult review(ReviewInput input) {
        Objects.requireNonNull(input, "input");
        return switch (mode) {
            case HEURISTIC -> heuristicEngine.review(input);
            case LLM -> llmEngine.review(input);
            case AUTO -> reviewAuto(input);
        };
    }

    private ReviewResult reviewAuto(ReviewInput input) {
        if (!llmConfigured) {
            return heuristicEngine.review(input);
        }
        try {
            return llmEngine.review(input);
        } catch (ReviewEngineException ex) {
            log.warn("llm_review_failed_falling_back_to_heuristic reason={}", ex.getMessage());
            return heuristicEngine.review(input).withEngine(ReviewEngineType.HEURISTIC_FALLBACK, null);
        }
    }
}
