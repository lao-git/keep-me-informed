package io.github.laogit.keepmeinformed.feed;

import com.jayway.jsonpath.JsonPath;
import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.review.ReviewResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FeedApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FeedRepository feedRepository;

    @Autowired
    private ArticleRepository articleRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @BeforeEach
    void setUp() {
        cleanDatabase();
    }

    @AfterEach
    void tearDown() {
        cleanDatabase();
    }

    @Test
    void listsNoFeedsInitially() throws Exception {
        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.feeds").isArray())
                .andExpect(jsonPath("$.feeds").isEmpty());
    }

    @Test
    void addsFeedWithTrimmedFieldsAndReturnsCreatedShape() throws Exception {
        String created = postFeed("{\"name\":\"  BBC News  \",\"url\":\"  https://feeds.bbci.co.uk/news/rss.xml  \"}")
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.name").value("BBC News"))
                .andExpect(jsonPath("$.url").value("https://feeds.bbci.co.uk/news/rss.xml"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.lastFetchedAt").isEmpty())
                .andExpect(jsonPath("$.lastFetchStatus").isEmpty())
                .andExpect(jsonPath("$.lastFetchMessage").isEmpty())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();

        assertThat(feedRepository.count()).isEqualTo(1);
        FeedEntity stored = feedRepository.findById(id).orElseThrow();
        assertThat(stored.getName()).isEqualTo("BBC News");
        assertThat(stored.getUrl()).isEqualTo("https://feeds.bbci.co.uk/news/rss.xml");
        assertThat(stored.isActive()).isTrue();
        assertThat(stored.getLastFetchedAt()).isNull();
        assertThat(stored.getLastFetchStatus()).isNull();
        assertThat(stored.getLastFetchMessage()).isNull();

        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds.length()").value(1))
                .andExpect(jsonPath("$.feeds[0].id").value(id))
                .andExpect(jsonPath("$.feeds[0].name").value("BBC News"))
                .andExpect(jsonPath("$.feeds[0].url").value("https://feeds.bbci.co.uk/news/rss.xml"))
                .andExpect(jsonPath("$.feeds[0].active").value(true))
                .andExpect(jsonPath("$.feeds[0].createdAt").isString())
                .andExpect(jsonPath("$.feeds[0].lastFetchedAt").isEmpty())
                .andExpect(jsonPath("$.feeds[0].lastFetchStatus").isEmpty())
                .andExpect(jsonPath("$.feeds[0].lastFetchMessage").isEmpty());
    }

    @Test
    void listsFeedsOrderedById() throws Exception {
        postFeed("{\"name\":\"First Feed\",\"url\":\"https://example.com/first.xml\"}")
                .andExpect(status().isCreated());
        postFeed("{\"name\":\"Second Feed\",\"url\":\"https://example.com/second.xml\"}")
                .andExpect(status().isCreated());
        postFeed("{\"name\":\"Third Feed\",\"url\":\"https://example.com/third.xml\"}")
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds.length()").value(3))
                .andExpect(jsonPath("$.feeds[0].name").value("First Feed"))
                .andExpect(jsonPath("$.feeds[1].name").value("Second Feed"))
                .andExpect(jsonPath("$.feeds[2].name").value("Third Feed"))
                .andExpect(jsonPath("$.feeds[0].id").isNumber())
                .andExpect(jsonPath("$.feeds[1].id").isNumber())
                .andExpect(jsonPath("$.feeds[2].id").isNumber());
    }

    @Test
    void exposesLastFetchStatusTimestampsAndMessage() throws Exception {
        FeedEntity feed = feedRepository.save(FeedEntity.create(
                "Status Feed", "https://example.com/status.xml", Instant.parse("2024-01-01T00:00:00Z")));

        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds[0].createdAt").value("2024-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.feeds[0].lastFetchedAt").isEmpty())
                .andExpect(jsonPath("$.feeds[0].lastFetchStatus").isEmpty())
                .andExpect(jsonPath("$.feeds[0].lastFetchMessage").isEmpty());

        FeedEntity success = feedRepository.findById(feed.getId()).orElseThrow();
        success.markFetchSuccess(Instant.parse("2024-01-02T03:04:05Z"), "Fetched 2 items, 1 new");
        feedRepository.save(success);

        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds[0].lastFetchStatus").value("ok"))
                .andExpect(jsonPath("$.feeds[0].lastFetchedAt").value("2024-01-02T03:04:05Z"))
                .andExpect(jsonPath("$.feeds[0].lastFetchMessage").value("Fetched 2 items, 1 new"));

        FeedEntity error = feedRepository.findById(feed.getId()).orElseThrow();
        error.markFetchError(Instant.parse("2024-01-03T05:06:07Z"), "Feed returned HTTP 500.");
        feedRepository.save(error);

        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds[0].lastFetchStatus").value("error"))
                .andExpect(jsonPath("$.feeds[0].lastFetchedAt").value("2024-01-03T05:06:07Z"))
                .andExpect(jsonPath("$.feeds[0].lastFetchMessage").value("Feed returned HTTP 500."));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "null",
            "{\"name\":\"Only name\"}",
            "{\"url\":\"https://example.com/feed\"}",
            "{\"name\":\"\",\"url\":\"https://example.com/feed\"}",
            "{\"name\":\"   \",\"url\":\"https://example.com/feed\"}",
            "{\"name\":\"Valid\",\"url\":\"\"}",
            "{\"name\":\"Valid\",\"url\":\"   \"}",
            "{\"name\":\"Valid\",\"url\":\"not a url\"}",
            "{\"name\":\"Valid\",\"url\":\"ftp://example.com/feed\"}",
            "{\"name\":\"Valid\",\"url\":\"file:///etc/passwd\"}",
            "{\"name\":\"Valid\",\"url\":\"javascript:alert(1)\"}",
            "{\"name\":\"Valid\",\"url\":\"https:///no-host\"}",
            "{\"name\":\"Valid\",\"url\":\"http://\"}",
            "{\"name\":\"Valid\",\"url\":\"https://example.com:99999/feed\"}",
            "{\"name\":\"Valid\",\"url\":\"https://example.com:0/feed\"}",
            "{\"name\":\"Valid\",\"url\":\"https://exa mple.com/feed\"}"
    })
    void rejectsInvalidPayloadsWith400AndNoPartialRow(String body) throws Exception {
        postFeed(body)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("invalid_feed"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        assertThat(feedRepository.count()).isZero();
    }

    @Test
    void rejectsMissingBodyWith400AndNoPartialRow() throws Exception {
        mockMvc.perform(post("/api/feeds").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_feed"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        assertThat(feedRepository.count()).isZero();
    }

    @Test
    void rejectsNameOver120CharactersAndAcceptsNameAt120() throws Exception {
        String tooLong = "a".repeat(121);
        postFeed("{\"name\":\"" + tooLong + "\",\"url\":\"https://example.com/feed\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_feed"));
        assertThat(feedRepository.count()).isZero();

        String atLimit = "a".repeat(120);
        postFeed("{\"name\":\"" + atLimit + "\",\"url\":\"https://example.com/feed\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(atLimit));
        assertThat(feedRepository.count()).isEqualTo(1);
    }

    @Test
    void rejectsUrlOver1024CharactersAndAcceptsUrlAt1024() throws Exception {
        String prefix = "https://example.com/";
        String tooLong = prefix + "a".repeat(1025 - prefix.length());
        postFeed("{\"name\":\"Valid\",\"url\":\"" + tooLong + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_feed"));
        assertThat(feedRepository.count()).isZero();

        String atLimit = prefix + "a".repeat(1024 - prefix.length());
        postFeed("{\"name\":\"Valid\",\"url\":\"" + atLimit + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.url").value(atLimit));
        assertThat(feedRepository.count()).isEqualTo(1);
    }

    @Test
    void rejectsDuplicateUrlWith409() throws Exception {
        postFeed("{\"name\":\"Original\",\"url\":\"https://example.com/feed.xml\"}")
                .andExpect(status().isCreated());

        postFeed("{\"name\":\"Different name\",\"url\":\"https://example.com/feed.xml\"}")
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("feed_already_exists"))
                .andExpect(jsonPath("$.message").isNotEmpty());
        postFeed("{\"name\":\"Whitespace\",\"url\":\"  https://example.com/feed.xml  \"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("feed_already_exists"));
        assertThat(feedRepository.count()).isEqualTo(1);

        // Names are not unique: the same name with a different URL is allowed.
        postFeed("{\"name\":\"Original\",\"url\":\"https://example.com/other.xml\"}")
                .andExpect(status().isCreated());
        assertThat(feedRepository.count()).isEqualTo(2);
    }

    @Test
    void deletesFeedAndCascadesItsArticlesAndSubjects() throws Exception {
        Instant now = Instant.parse("2024-03-01T10:00:00Z");
        FeedEntity feed = feedRepository.save(FeedEntity.create(
                "Cascade Feed", "https://example.com/cascade.xml", now));
        ArticleEntity article = ArticleEntity.create(
                feed, "ext-1", "a".repeat(64), "Cascade story",
                "https://example.com/cascade-story", "Author", "Summary", now, now);
        article.applyReview(new ReviewResult(
                Category.TECHNOLOGY, List.of("AI"), 80, 70, "Review summary",
                "Relevant", "Impactful", ReviewEngineType.HEURISTIC, null), now);
        articleRepository.save(article);
        assertThat(articleRepository.count()).isEqualTo(1);
        assertThat(count("article_subjects")).isEqualTo(1);

        mockMvc.perform(delete("/api/feeds/{id}", feed.getId()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(feedRepository.findById(feed.getId())).isEmpty();
        assertThat(articleRepository.count()).isZero();
        assertThat(count("article_subjects")).isZero();
        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds").isEmpty());
    }

    @Test
    void deletesFeedWithoutArticles() throws Exception {
        String created = postFeed("{\"name\":\"Plain Feed\",\"url\":\"https://example.com/plain.xml\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();

        mockMvc.perform(delete("/api/feeds/{id}", id))
                .andExpect(status().isNoContent());

        assertThat(feedRepository.count()).isZero();
        mockMvc.perform(get("/api/feeds"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feeds").isEmpty());
    }

    @Test
    void deletingMissingFeedReturns404() throws Exception {
        mockMvc.perform(delete("/api/feeds/{id}", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("feed_not_found"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        // Deleting the same feed twice is a 404 on the second call.
        String created = postFeed("{\"name\":\"Twice\",\"url\":\"https://example.com/twice.xml\"}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();
        mockMvc.perform(delete("/api/feeds/{id}", id)).andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/feeds/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("feed_not_found"));
    }

    private ResultActions postFeed(String json) throws Exception {
        return mockMvc.perform(post("/api/feeds")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private long count(String table) {
        return jdbcClient.sql("select count(*) from " + table).query(Long.class).single();
    }

    private void cleanDatabase() {
        jdbcClient.sql("delete from article_subjects").update();
        jdbcClient.sql("delete from articles").update();
        jdbcClient.sql("delete from feeds").update();
    }
}
