package io.github.laogit.keepmeinformed.ingestion;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.feed.FeedRepository;
import io.github.laogit.keepmeinformed.feed.FetchStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class FeedIngestionIntegrationTest {

    @Autowired
    private FeedIngestionService ingestionService;

    @Autowired
    private FeedRepository feedRepository;

    @Autowired
    private ArticleRepository articleRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private Clock clock;

    private LocalFeedServer server;

    @BeforeEach
    void setUp() {
        cleanDatabase();
        server = new LocalFeedServer();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
        }
        cleanDatabase();
    }

    @Test
    void ingestsFeedPersistsPendingArticlesAndUpdatesStatus() {
        server.route("/feed-a", 200, rss(
                "<item><title>AI &amp; &lt;b&gt;Policy&lt;/b&gt;</title>"
                        + "<link>https://example.com/story/1?utm_source=rss&amp;utm_medium=feed#top</link>"
                        + "<guid isPermaLink=\"false\">story-1</guid>"
                        + "<dc:creator>Jane Doe</dc:creator>"
                        + "<pubDate>Mon, 01 Jan 2024 10:00:00 GMT</pubDate>"
                        + "<description><![CDATA[<p>Summary &amp; <b>bold</b> text</p>]]></description></item>",
                "<item><title>Second story</title><link>https://example.com/story/2</link>"
                        + "<description>Plain summary</description></item>"));
        FeedEntity feed = addFeed("Feed A", server.url("/feed-a"));
        Instant before = clock.instant();

        IngestionReport report = ingestionService.ingestAll();

        Instant after = clock.instant();
        assertThat(report.feedsAttempted()).isEqualTo(1);
        assertThat(report.feedsSucceeded()).isEqualTo(1);
        assertThat(report.feedsFailed()).isZero();
        assertThat(report.itemsFetched()).isEqualTo(2);
        assertThat(report.newArticles()).isEqualTo(2);
        assertThat(report.failures()).isEmpty();

        FeedEntity updated = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(updated.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(updated.getLastFetchMessage()).isEqualTo("Fetched 2 items, 2 new");
        assertThat(updated.getLastFetchedAt()).isNotNull().isAfterOrEqualTo(before).isBeforeOrEqualTo(after);

        List<ArticleEntity> articles = articleRepository.findAllWithFeed();
        assertThat(articles).hasSize(2);
        ArticleEntity first = articles.get(0);
        assertThat(first.getFeed().getId()).isEqualTo(feed.getId());
        assertThat(first.getSourceName()).isEqualTo("Feed A");
        assertThat(first.getTitle()).isEqualTo("AI & Policy");
        assertThat(first.getUrl()).isEqualTo("https://example.com/story/1?utm_source=rss&utm_medium=feed#top");
        assertThat(first.getExternalId()).isEqualTo("story-1");
        assertThat(first.getAuthor()).isEqualTo("Jane Doe");
        assertThat(first.getSummary()).isEqualTo("Summary & bold text");
        assertThat(first.getPublishedAt()).isEqualTo(Instant.parse("2024-01-01T10:00:00Z"));
        assertThat(first.getFetchedAt()).isEqualTo(updated.getLastFetchedAt());
        assertThat(first.getDedupeKey())
                .isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/story/1"))
                .matches("[0-9a-f]{64}");
        assertThat(first.getReviewStatus()).isEqualTo(ReviewStatus.PENDING);
        assertThat(first.getCategory()).isNull();
        assertThat(jdbcClient.sql("select count(*) from article_subjects").query(Long.class).single()).isZero();
        assertThat(first.getRelevanceScore()).isNull();
        assertThat(first.getImpactScore()).isNull();
        assertThat(first.getPriorityScore()).isNull();
        assertThat(first.getReviewedAt()).isNull();

        ArticleEntity second = articles.get(1);
        assertThat(second.getTitle()).isEqualTo("Second story");
        assertThat(second.getSummary()).isEqualTo("Plain summary");
        assertThat(second.getAuthor()).isNull();
        assertThat(second.getPublishedAt()).isNull();
        assertThat(second.getFetchedAt()).isEqualTo(first.getFetchedAt());
        assertThat(second.getDedupeKey()).isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/story/2"));
        assertThat(second.getReviewStatus()).isEqualTo(ReviewStatus.PENDING);
    }

    @Test
    void secondRunCreatesNoDuplicatesAndKeepsExistingRows() {
        server.route("/feed-a", 200, rss(
                item("Story one", "https://example.com/story/1"),
                item("Story two", "https://example.com/story/2")));
        FeedEntity feed = addFeed("Feed A", server.url("/feed-a"));

        IngestionReport first = ingestionService.ingestAll();

        assertThat(first.newArticles()).isEqualTo(2);
        List<ArticleEntity> articlesBefore = articleRepository.findAllWithFeed();
        Instant firstFetchedAt = feedRepository.findById(feed.getId()).orElseThrow().getLastFetchedAt();
        assertThat(articlesBefore).hasSize(2);

        IngestionReport second = ingestionService.ingestAll();

        assertThat(second.feedsAttempted()).isEqualTo(1);
        assertThat(second.feedsSucceeded()).isEqualTo(1);
        assertThat(second.feedsFailed()).isZero();
        assertThat(second.itemsFetched()).isEqualTo(2);
        assertThat(second.newArticles()).isZero();
        assertThat(second.failures()).isEmpty();
        assertThat(articleRepository.count()).isEqualTo(2);
        List<ArticleEntity> articlesAfter = articleRepository.findAllWithFeed();
        assertThat(articlesAfter).extracting(ArticleEntity::getId)
                .containsExactlyElementsOf(articlesBefore.stream().map(ArticleEntity::getId).toList());
        assertThat(articlesAfter).extracting(ArticleEntity::getFetchedAt)
                .containsExactlyElementsOf(articlesBefore.stream().map(ArticleEntity::getFetchedAt).toList());
        assertThat(articlesAfter).extracting(ArticleEntity::getDedupeKey).doesNotHaveDuplicates();

        FeedEntity updated = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(updated.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(updated.getLastFetchMessage()).isEqualTo("Fetched 2 items, 0 new");
        assertThat(updated.getLastFetchedAt()).isAfterOrEqualTo(firstFetchedAt);
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    void deduplicatesAcrossRunsWhenLinksAndFeedContentChange() {
        AtomicReference<String> feedBody = new AtomicReference<>(rss(
                item("Story one", "https://example.com/story/1?utm_source=rss"),
                item("Story two", "https://example.com/story/2?utm_source=rss")));
        server.route("/dynamic", exchange -> {
            byte[] bytes = feedBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/rss+xml; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            } catch (IOException ignored) {
                // Nothing to do in a test server.
            }
        });
        FeedEntity feed = addFeed("Dynamic Feed", server.url("/dynamic"));

        IngestionReport first = ingestionService.ingestAll();

        assertThat(first.itemsFetched()).isEqualTo(2);
        assertThat(first.newArticles()).isEqualTo(2);
        List<Long> originalIds = articleRepository.findAllWithFeed().stream().map(ArticleEntity::getId).toList();

        // Same stories return with different tracking parameters, a different order and a new story.
        feedBody.set(rss(
                item("Story two", "https://example.com/story/2?utm_campaign=newsletter&amp;fbclid=abc#top"),
                item("Story one", "https://example.com/story/1?utm_medium=email&amp;gclid=xyz#comments"),
                item("Story three", "https://example.com/story/3")));

        IngestionReport second = ingestionService.ingestAll();

        assertThat(second.feedsAttempted()).isEqualTo(1);
        assertThat(second.feedsSucceeded()).isEqualTo(1);
        assertThat(second.feedsFailed()).isZero();
        assertThat(second.itemsFetched()).isEqualTo(3);
        assertThat(second.newArticles()).isEqualTo(1);
        assertThat(second.failures()).isEmpty();
        List<ArticleEntity> articles = articleRepository.findAllWithFeed();
        assertThat(articles).hasSize(3);
        assertThat(articles).extracting(ArticleEntity::getTitle)
                .containsExactly("Story one", "Story two", "Story three");
        assertThat(articles.subList(0, 2)).extracting(ArticleEntity::getId)
                .containsExactlyElementsOf(originalIds);
        assertThat(articles).extracting(ArticleEntity::getDedupeKey).doesNotHaveDuplicates();
        FeedEntity updated = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(updated.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(updated.getLastFetchMessage()).isEqualTo("Fetched 3 items, 1 new");

        IngestionReport third = ingestionService.ingestAll();

        assertThat(third.itemsFetched()).isEqualTo(3);
        assertThat(third.newArticles()).isZero();
        assertThat(articleRepository.count()).isEqualTo(3);
        assertThat(feedRepository.findById(feed.getId()).orElseThrow().getLastFetchMessage())
                .isEqualTo("Fetched 3 items, 0 new");
    }

    @Test
    void deduplicatesWithinRunAcrossFeedsAndAgainstPreloadedKeys() {
        server.route("/feed-a", 200, rss(
                item("Preexisting story", "https://EXAMPLE.com:443/story/preexisting?utm_source=rss#top"),
                item("Shared story", "https://example.com/story/shared?utm_source=rss&amp;fbclid=abc#top"),
                item("Shared story duplicate", "https://example.com/story/shared?utm_medium=email&amp;gclid=xyz")));
        server.route("/feed-b", 200, rss(
                item("Shared story syndicated", "https://example.com/story/shared?utm_campaign=newsletter"),
                item("Unique B story", "https://example.com/story/unique-b")));
        FeedEntity feedA = addFeed("Feed A", server.url("/feed-a"));
        FeedEntity feedB = addFeed("Feed B", server.url("/feed-b"));
        String preexistingKey = DedupeKeyGenerator.sha256Hex("https://example.com/story/preexisting");
        articleRepository.save(ArticleEntity.create(
                feedA, "existing-1", preexistingKey, "Preexisting story",
                "https://example.com/story/preexisting", "Old Author", "Old summary", null, clock.instant()));

        IngestionReport report = ingestionService.ingestAll();

        assertThat(report.feedsAttempted()).isEqualTo(2);
        assertThat(report.feedsSucceeded()).isEqualTo(2);
        assertThat(report.feedsFailed()).isZero();
        // Feed A contributes 3 entries and feed B 2, all counted before dedupe.
        assertThat(report.itemsFetched()).isEqualTo(5);
        assertThat(report.newArticles()).isEqualTo(2);
        assertThat(report.failures()).isEmpty();

        List<ArticleEntity> articles = articleRepository.findAllWithFeed();
        assertThat(articles).extracting(ArticleEntity::getTitle)
                .containsExactly("Preexisting story", "Shared story", "Unique B story");
        assertThat(articles).extracting(ArticleEntity::getDedupeKey).doesNotHaveDuplicates();
        assertThat(articles.get(1).getDedupeKey())
                .isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/story/shared"));
        assertThat(articles.get(2).getDedupeKey())
                .isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/story/unique-b"));
        assertThat(articles.get(0).getSummary()).isEqualTo("Old summary");

        Map<Long, FeedEntity> feedsById = feedRepository.findAllByOrderByIdAsc().stream()
                .collect(Collectors.toMap(FeedEntity::getId, Function.identity()));
        FeedEntity storedA = feedsById.get(feedA.getId());
        FeedEntity storedB = feedsById.get(feedB.getId());
        assertThat(storedA.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(storedA.getLastFetchMessage()).isEqualTo("Fetched 3 items, 1 new");
        assertThat(storedB.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(storedB.getLastFetchMessage()).isEqualTo("Fetched 2 items, 1 new");

        IngestionReport rerun = ingestionService.ingestAll();

        assertThat(rerun.itemsFetched()).isEqualTo(5);
        assertThat(rerun.newArticles()).isZero();
        assertThat(articleRepository.count()).isEqualTo(3);
        assertThat(feedRepository.findById(feedA.getId()).orElseThrow().getLastFetchMessage())
                .isEqualTo("Fetched 3 items, 0 new");
        assertThat(feedRepository.findById(feedB.getId()).orElseThrow().getLastFetchMessage())
                .isEqualTo("Fetched 2 items, 0 new");
    }

    @Test
    void isolatesPerFeedFailuresAndReportsConciseStatuses() {
        server.route("/ok-a", 200, rss(
                item("A one", "https://example.com/a/1"),
                item("A two", "https://example.com/a/2")));
        server.route("/ok-b", 200, rss(item("B one", "https://example.com/b/1")));
        server.route("/http-error", 503, "unavailable");
        server.route("/malformed", 200, "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><item><title>Broken");
        String httpErrorUrl = server.url("/http-error");
        String malformedUrl = server.url("/malformed");
        String closedUrl = LocalFeedServer.closedPortUrl();
        addFeed("HTTP Error Feed", httpErrorUrl);
        addFeed("Malformed Feed", malformedUrl);
        addFeed("Success A", server.url("/ok-a"));
        addFeed("Connection Failure Feed", closedUrl);
        addFeed("Bad Scheme Feed", "file:///etc/passwd");
        addFeed("Success B", server.url("/ok-b"));

        IngestionReport report = ingestionService.ingestAll();

        assertThat(report.feedsAttempted()).isEqualTo(6);
        assertThat(report.feedsSucceeded()).isEqualTo(2);
        assertThat(report.feedsFailed()).isEqualTo(4);
        assertThat(report.itemsFetched()).isEqualTo(3);
        assertThat(report.newArticles()).isEqualTo(3);
        assertThat(report.failures()).extracting(FeedFailure::feed)
                .containsExactly("HTTP Error Feed", "Malformed Feed", "Connection Failure Feed", "Bad Scheme Feed");
        assertThat(report.failures()).extracting(FeedFailure::url)
                .containsExactly(httpErrorUrl, malformedUrl, closedUrl, "file:///etc/passwd");
        assertThat(report.failures()).allSatisfy(failure -> {
            assertThat(failure.message()).isNotBlank().hasSizeLessThanOrEqualTo(500);
        });

        Map<String, FeedFailure> failuresByFeed = report.failures().stream()
                .collect(Collectors.toMap(FeedFailure::feed, Function.identity()));
        assertThat(failuresByFeed.get("HTTP Error Feed").message()).isEqualTo("Feed returned HTTP 503.");
        assertThat(failuresByFeed.get("Malformed Feed").message()).startsWith("Could not parse feed:");
        assertThat(failuresByFeed.get("Connection Failure Feed").message()).isEqualTo("Could not connect to feed.");
        assertThat(failuresByFeed.get("Bad Scheme Feed").message()).isEqualTo("Feed URL must use http or https.");

        Map<String, FeedEntity> stored = feedRepository.findAllByOrderByIdAsc().stream()
                .collect(Collectors.toMap(FeedEntity::getName, Function.identity()));
        FeedEntity successA = stored.get("Success A");
        assertThat(successA.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(successA.getLastFetchMessage()).isEqualTo("Fetched 2 items, 2 new");
        assertThat(successA.getLastFetchedAt()).isNotNull();
        FeedEntity successB = stored.get("Success B");
        assertThat(successB.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(successB.getLastFetchMessage()).isEqualTo("Fetched 1 items, 1 new");
        assertThat(successB.getLastFetchedAt()).isNotNull();

        for (String failedName : List.of("HTTP Error Feed", "Malformed Feed", "Connection Failure Feed", "Bad Scheme Feed")) {
            FeedEntity failed = stored.get(failedName);
            assertThat(failed.getLastFetchStatus()).as(failedName).isEqualTo(FetchStatus.ERROR);
            assertThat(failed.getLastFetchedAt()).as(failedName).isNotNull();
            assertThat(failed.getLastFetchMessage()).as(failedName)
                    .isEqualTo(failuresByFeed.get(failedName).message())
                    .isNotBlank()
                    .hasSizeLessThanOrEqualTo(500);
        }

        List<ArticleEntity> articles = articleRepository.findAllWithFeed();
        assertThat(articles).extracting(ArticleEntity::getTitle).containsExactly("A one", "A two", "B one");
        assertThat(articles).extracting(article -> article.getFeed().getName())
                .containsExactly("Success A", "Success A", "Success B");

        IngestionReport second = ingestionService.ingestAll();

        assertThat(second.feedsAttempted()).isEqualTo(6);
        assertThat(second.feedsSucceeded()).isEqualTo(2);
        assertThat(second.feedsFailed()).isEqualTo(4);
        assertThat(second.itemsFetched()).isEqualTo(3);
        assertThat(second.newArticles()).isZero();
        assertThat(second.failures()).hasSize(4);
        assertThat(articleRepository.count()).isEqualTo(3);
    }

    @Test
    void updatesStatusToErrorWhenFeedLaterFailsAndRecoversOnNextSuccess() {
        AtomicInteger status = new AtomicInteger(200);
        AtomicReference<String> feedBody = new AtomicReference<>(rss(
                item("Kept story", "https://example.com/kept")));
        server.route("/flaky", exchange -> {
            byte[] bytes = feedBody.get().getBytes(StandardCharsets.UTF_8);
            if (status.get() == 200) {
                exchange.getResponseHeaders().set("Content-Type", "application/rss+xml; charset=utf-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(bytes);
                } catch (IOException ignored) {
                    // Nothing to do in a test server.
                }
            } else {
                exchange.sendResponseHeaders(status.get(), -1);
                exchange.close();
            }
        });
        FeedEntity feed = addFeed("Flaky Feed", server.url("/flaky"));

        IngestionReport first = ingestionService.ingestAll();
        assertThat(first.feedsSucceeded()).isEqualTo(1);
        assertThat(first.newArticles()).isEqualTo(1);
        Instant firstFetchedAt = feedRepository.findById(feed.getId()).orElseThrow().getLastFetchedAt();

        status.set(500);
        IngestionReport failedRun = ingestionService.ingestAll();

        assertThat(failedRun.feedsAttempted()).isEqualTo(1);
        assertThat(failedRun.feedsSucceeded()).isZero();
        assertThat(failedRun.feedsFailed()).isEqualTo(1);
        assertThat(failedRun.itemsFetched()).isZero();
        assertThat(failedRun.newArticles()).isZero();
        assertThat(failedRun.failures()).extracting(FeedFailure::feed).containsExactly("Flaky Feed");
        assertThat(failedRun.failures().get(0).message()).isEqualTo("Feed returned HTTP 500.");
        FeedEntity failed = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(failed.getLastFetchStatus()).isEqualTo(FetchStatus.ERROR);
        assertThat(failed.getLastFetchMessage()).isEqualTo("Feed returned HTTP 500.");
        assertThat(failed.getLastFetchedAt()).isAfterOrEqualTo(firstFetchedAt);
        assertThat(articleRepository.findAllWithFeed()).extracting(ArticleEntity::getTitle)
                .containsExactly("Kept story");

        status.set(200);
        feedBody.set(rss(
                item("Kept story", "https://example.com/kept?utm_source=newsletter"),
                item("New story", "https://example.com/new")));
        IngestionReport recoveredRun = ingestionService.ingestAll();

        assertThat(recoveredRun.feedsAttempted()).isEqualTo(1);
        assertThat(recoveredRun.feedsSucceeded()).isEqualTo(1);
        assertThat(recoveredRun.feedsFailed()).isZero();
        assertThat(recoveredRun.itemsFetched()).isEqualTo(2);
        assertThat(recoveredRun.newArticles()).isEqualTo(1);
        assertThat(recoveredRun.failures()).isEmpty();
        FeedEntity recovered = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(recovered.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(recovered.getLastFetchMessage()).isEqualTo("Fetched 2 items, 1 new");
        assertThat(articleRepository.findAllWithFeed()).extracting(ArticleEntity::getTitle)
                .containsExactly("Kept story", "New story");
    }

    @Test
    void ingestsNothingWhenThereAreNoActiveFeeds() {
        IngestionReport report = ingestionService.ingestAll();

        assertThat(report.feedsAttempted()).isZero();
        assertThat(report.feedsSucceeded()).isZero();
        assertThat(report.feedsFailed()).isZero();
        assertThat(report.itemsFetched()).isZero();
        assertThat(report.newArticles()).isZero();
        assertThat(report.failures()).isEmpty();
        assertThat(articleRepository.count()).isZero();
    }

    @Test
    void marksSuccessForFeedWithoutItems() {
        server.route("/empty-feed", 200, rss());
        FeedEntity feed = addFeed("Empty Feed", server.url("/empty-feed"));

        IngestionReport report = ingestionService.ingestAll();

        assertThat(report.feedsAttempted()).isEqualTo(1);
        assertThat(report.feedsSucceeded()).isEqualTo(1);
        assertThat(report.feedsFailed()).isZero();
        assertThat(report.itemsFetched()).isZero();
        assertThat(report.newArticles()).isZero();
        assertThat(report.failures()).isEmpty();
        FeedEntity updated = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(updated.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(updated.getLastFetchMessage()).isEqualTo("Fetched 0 items, 0 new");
        assertThat(updated.getLastFetchedAt()).isNotNull();
        assertThat(articleRepository.count()).isZero();
    }

    @Test
    void appliesMaxItemsPerFeedAndKeepsFeedOrder() {
        server.route("/many", 200, rssWithNumberedItems(30));
        FeedEntity feed = addFeed("Many Feed", server.url("/many"));

        IngestionReport report = ingestionService.ingestAll();

        assertThat(report.itemsFetched()).isEqualTo(25);
        assertThat(report.newArticles()).isEqualTo(25);
        List<ArticleEntity> articles = articleRepository.findAllWithFeed();
        assertThat(articles).hasSize(25);
        assertThat(articles).extracting(ArticleEntity::getTitle)
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 25)
                        .mapToObj(index -> "Story " + index)
                        .toList());
        FeedEntity updated = feedRepository.findById(feed.getId()).orElseThrow();
        assertThat(updated.getLastFetchStatus()).isEqualTo(FetchStatus.OK);
        assertThat(updated.getLastFetchMessage()).isEqualTo("Fetched 25 items, 25 new");

        IngestionReport second = ingestionService.ingestAll();

        assertThat(second.itemsFetched()).isEqualTo(25);
        assertThat(second.newArticles()).isZero();
        assertThat(articleRepository.count()).isEqualTo(25);
        assertThat(feedRepository.findById(feed.getId()).orElseThrow().getLastFetchMessage())
                .isEqualTo("Fetched 25 items, 0 new");
    }

    @Test
    void skipsInactiveFeeds() {
        server.route("/active", 200, rss(item("Active story", "https://example.com/active/1")));
        server.route("/inactive", 200, rss(item("Inactive story", "https://example.com/inactive/1")));
        addFeed("Active Feed", server.url("/active"));
        FeedEntity inactive = addFeed("Inactive Feed", server.url("/inactive"));
        jdbcClient.sql("update feeds set active = false where id = :id")
                .param("id", inactive.getId())
                .update();

        IngestionReport report = ingestionService.ingestAll();

        assertThat(report.feedsAttempted()).isEqualTo(1);
        assertThat(report.feedsSucceeded()).isEqualTo(1);
        assertThat(report.feedsFailed()).isZero();
        assertThat(report.itemsFetched()).isEqualTo(1);
        assertThat(report.newArticles()).isEqualTo(1);
        assertThat(server.requests()).extracting(LocalFeedServer.RecordedRequest::path)
                .containsExactly("/active");
        FeedEntity inactiveAfter = feedRepository.findById(inactive.getId()).orElseThrow();
        assertThat(inactiveAfter.getLastFetchStatus()).isNull();
        assertThat(inactiveAfter.getLastFetchedAt()).isNull();
        assertThat(inactiveAfter.getLastFetchMessage()).isNull();
        assertThat(articleRepository.findAllWithFeed()).extracting(ArticleEntity::getTitle)
                .containsExactly("Active story");
    }

    private FeedEntity addFeed(String name, String url) {
        return feedRepository.save(FeedEntity.create(name, url, clock.instant()));
    }

    private void cleanDatabase() {
        jdbcClient.sql("delete from article_subjects").update();
        jdbcClient.sql("delete from articles").update();
        jdbcClient.sql("delete from feeds").update();
    }

    private static String rss(String... items) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<rss version=\"2.0\" xmlns:content=\"http://purl.org/rss/1.0/modules/content/\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><channel>"
                + "<title>Test Feed</title><link>https://example.com/</link><description>Test feed</description>"
                + String.join("", items)
                + "</channel></rss>";
    }

    private static String item(String title, String link) {
        return "<item><title>" + title + "</title><link>" + link + "</link></item>";
    }

    private static String rssWithNumberedItems(int count) {
        StringBuilder xml = new StringBuilder();
        for (int index = 1; index <= count; index++) {
            xml.append(item("Story " + index, "https://example.com/many/" + index));
        }
        return rss(xml.toString());
    }
}
