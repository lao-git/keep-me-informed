package io.github.laogit.keepmeinformed.article;

import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.feed.FeedRepository;
import io.github.laogit.keepmeinformed.review.ReviewResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ArticleApiIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ArticleRepository articleRepository;

    @Autowired
    private FeedRepository feedRepository;

    private FeedEntity feed;

    @BeforeEach
    void setUp() {
        articleRepository.deleteAll();
        feedRepository.deleteAll();
        feed = feedRepository.save(FeedEntity.create("Test Wire", "https://example.test/feed.xml", NOW));
    }

    @Test
    void listsOnlyReviewedArticlesOrderedByPriorityByDefault() throws Exception {
        ArticleEntity top = saveReviewed("key-top", "Top story", "https://example.test/top", Category.TECHNOLOGY,
                List.of("Artificial Intelligence", "Regulation"), 95, 90, Instant.parse("2026-12-10T08:00:00Z"));
        saveReviewed("key-mid", "Mid story", "https://example.test/mid", Category.WORLD,
                List.of("World Affairs"), 60, 60, Instant.parse("2026-12-15T08:00:00Z"));
        saveReviewed("key-low", "Low story", "https://example.test/low", Category.SPORTS,
                List.of("Football"), 10, 20, Instant.parse("2026-12-16T08:00:00Z"));
        ArticleEntity pending = ArticleEntity.create(feed, null, "key-pending", "Not reviewed yet",
                "https://example.test/pending", null, "excerpt", NOW, NOW);
        articleRepository.save(pending);

        mockMvc.perform(get("/api/articles"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("default-src 'self'")))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.limit").value(30))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.items[0].id").value(top.getId()))
                .andExpect(jsonPath("$.items[0].title").value("Top story"))
                .andExpect(jsonPath("$.items[0].source").value("Test Wire"))
                .andExpect(jsonPath("$.items[0].category").value("TECHNOLOGY"))
                .andExpect(jsonPath("$.items[0].subjects", contains("Artificial Intelligence", "Regulation")))
                .andExpect(jsonPath("$.items[0].relevance").value(95))
                .andExpect(jsonPath("$.items[0].impact").value(90))
                .andExpect(jsonPath("$.items[0].priority").value(93))
                .andExpect(jsonPath("$.items[0].summary").value("Summary for Top story"))
                .andExpect(jsonPath("$.items[0].engine").value("heuristic"))
                .andExpect(jsonPath("$.items[0].model").value(nullValue()))
                .andExpect(jsonPath("$.items[0].reviewedAt").value("2026-12-16T12:00:00Z"))
                .andExpect(jsonPath("$.items[1].title").value("Mid story"))
                .andExpect(jsonPath("$.items[2].title").value("Low story"));
    }

    @Test
    void filtersByCategorySubjectAndSearchText() throws Exception {
        saveReviewed("key-ai", "EU agrees AI Act enforcement plan", "https://example.test/ai", Category.TECHNOLOGY,
                List.of("Artificial Intelligence", "European Union"), 80, 75, Instant.parse("2026-12-15T08:00:00Z"));
        saveReviewed("key-health", "Hospitals trial new malaria vaccine", "https://example.test/health", Category.HEALTH,
                List.of("Malaria", "Vaccines"), 40, 70, Instant.parse("2026-12-14T08:00:00Z"));

        mockMvc.perform(get("/api/articles").param("category", "technology"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].title").value("EU agrees AI Act enforcement plan"));

        mockMvc.perform(get("/api/articles").param("subject", "artificial intelligence"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].title").value("EU agrees AI Act enforcement plan"));

        mockMvc.perform(get("/api/articles").param("q", "malaria"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Hospitals trial new malaria vaccine"));

        // Search also covers subjects and source names.
        mockMvc.perform(get("/api/articles").param("q", "european union"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        mockMvc.perform(get("/api/articles").param("q", "test wire"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));

        // Wildcard characters are treated literally.
        mockMvc.perform(get("/api/articles").param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        mockMvc.perform(get("/api/articles").param("category", "SCIENCE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    void supportsSortingPaginationAndCombinedFilters() throws Exception {
        saveReviewed("key-a", "AI chips story", "https://example.test/a", Category.TECHNOLOGY,
                List.of("Artificial Intelligence"), 90, 40, Instant.parse("2026-12-10T08:00:00Z"));
        saveReviewed("key-b", "AI safety summit", "https://example.test/b", Category.TECHNOLOGY,
                List.of("Artificial Intelligence"), 50, 95, Instant.parse("2026-12-12T08:00:00Z"));
        saveReviewed("key-c", "AI weekly roundup", "https://example.test/c", Category.BUSINESS,
                List.of("Artificial Intelligence"), 70, 70, Instant.parse("2026-12-14T08:00:00Z"));

        mockMvc.perform(get("/api/articles").param("sort", "relevance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("AI chips story"))
                .andExpect(jsonPath("$.items[1].title").value("AI weekly roundup"))
                .andExpect(jsonPath("$.items[2].title").value("AI safety summit"));

        mockMvc.perform(get("/api/articles").param("sort", "impact"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("AI safety summit"))
                .andExpect(jsonPath("$.items[1].title").value("AI weekly roundup"))
                .andExpect(jsonPath("$.items[2].title").value("AI chips story"));

        mockMvc.perform(get("/api/articles").param("sort", "newest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("AI weekly roundup"))
                .andExpect(jsonPath("$.items[2].title").value("AI chips story"));

        mockMvc.perform(get("/api/articles").param("sort", "priority").param("page", "0").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.limit").value(2))
                .andExpect(jsonPath("$.hasMore").value(true));

        mockMvc.perform(get("/api/articles").param("sort", "priority").param("page", "1").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.hasMore").value(false));

        mockMvc.perform(get("/api/articles").param("category", "TECHNOLOGY").param("q", "summit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].title").value("AI safety summit"));
    }

    @Test
    void returnsReviewedArticleByIdAnd404ForUnknownOrUnreviewed() throws Exception {
        ArticleEntity reviewed = saveReviewed("key-one", "One story", "https://example.test/one", Category.SCIENCE,
                List.of("Space"), 55, 65, NOW);
        ArticleEntity pending = articleRepository.save(ArticleEntity.create(feed, null, "key-two", "Pending",
                "https://example.test/two", null, null, NOW, NOW));

        mockMvc.perform(get("/api/articles/{id}", reviewed.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("One story"))
                .andExpect(jsonPath("$.priority").value(60));

        mockMvc.perform(get("/api/articles/{id}", pending.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("article_not_found"));

        mockMvc.perform(get("/api/articles/{id}", 999999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("article_not_found"));
    }

    @Test
    void rejectsInvalidQueryParametersWithStructuredErrors() throws Exception {
        mockMvc.perform(get("/api/articles").param("category", "NOT_A_CATEGORY"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_category"));

        mockMvc.perform(get("/api/articles").param("sort", "oldest"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_sort"));

        mockMvc.perform(get("/api/articles").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_pagination"));

        mockMvc.perform(get("/api/articles").param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_pagination"));

        mockMvc.perform(get("/api/articles").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_pagination"));

        mockMvc.perform(get("/api/articles").param("page", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_parameter"));
    }

    private ArticleEntity saveReviewed(String dedupeKey, String title, String url, Category category, List<String> subjects,
                                       int relevance, int impact, Instant publishedAt) {
        ArticleEntity article = ArticleEntity.create(feed, null, dedupeKey, title, url, "Reporter", "Excerpt for " + title,
                publishedAt, NOW);
        ReviewResult review = new ReviewResult(category, subjects, relevance, impact,
                "Summary for " + title,
                "Relevance rationale for " + title,
                "Impact rationale for " + title,
                ReviewEngineType.HEURISTIC, null);
        article.applyReview(review, NOW);
        return articleRepository.save(article);
    }
}
