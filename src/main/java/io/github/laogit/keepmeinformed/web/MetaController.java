package io.github.laogit.keepmeinformed.web;

import io.github.laogit.keepmeinformed.article.ArticleService;
import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.profile.InterestProfileEntity;
import io.github.laogit.keepmeinformed.review.ReviewResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/meta")
public class MetaController {

    private final KmiProperties properties;

    public MetaController(KmiProperties properties) {
        this.properties = properties;
    }

    @GetMapping
    public MetaResponse meta() {
        KmiProperties.Review.Mode mode = properties.review().mode();
        boolean llmConfigured = properties.llm().configured();
        String effectiveEngine = switch (mode) {
            case HEURISTIC -> "heuristic";
            case LLM -> "llm";
            case AUTO -> llmConfigured ? "llm" : "heuristic";
        };
        List<MetaResponse.CategoryOption> categories = Arrays.stream(Category.values())
                .map(category -> new MetaResponse.CategoryOption(category.name(), category.label()))
                .toList();
        MetaResponse.Limits limits = new MetaResponse.Limits(
                InterestProfileEntity.MAX_INTERESTS,
                InterestProfileEntity.MAX_INTEREST_LENGTH,
                ArticleService.MAX_PAGE_SIZE,
                ArticleService.DEFAULT_PAGE_SIZE,
                ReviewResult.MAX_SUBJECT_LENGTH);
        return new MetaResponse(
                new MetaResponse.ReviewMeta(mode.name().toLowerCase(Locale.ROOT), llmConfigured, effectiveEngine),
                categories,
                limits);
    }
}
