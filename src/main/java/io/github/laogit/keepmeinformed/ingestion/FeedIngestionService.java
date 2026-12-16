package io.github.laogit.keepmeinformed.ingestion;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.common.Texts;
import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.feed.FeedRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Fetches every active feed, parses its entries and stores the new ones as pending
 * articles.
 *
 * <p>Each feed is processed independently: a fetch, parse or persistence failure is
 * recorded on that feed and in the {@link IngestionReport}, and the run continues with
 * the remaining feeds. Existing dedupe keys are preloaded per batch with
 * {@link ArticleRepository#findByDedupeKeyIn}, and keys seen earlier in the same run
 * are remembered, so re-running ingestion never creates duplicate articles.</p>
 */
@Service
public class FeedIngestionService {

    private static final Logger log = LoggerFactory.getLogger(FeedIngestionService.class);

    private final FeedRepository feedRepository;
    private final ArticleRepository articleRepository;
    private final FeedFetcher feedFetcher;
    private final SyndFeedParser feedParser;
    private final KmiProperties properties;
    private final Clock clock;

    public FeedIngestionService(FeedRepository feedRepository, ArticleRepository articleRepository,
                                FeedFetcher feedFetcher, SyndFeedParser feedParser,
                                KmiProperties properties, Clock clock) {
        this.feedRepository = feedRepository;
        this.articleRepository = articleRepository;
        this.feedFetcher = feedFetcher;
        this.feedParser = feedParser;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Runs one ingestion pass over the active feeds.
     */
    public IngestionReport ingestAll() {
        List<FeedEntity> feeds = feedRepository.findByActiveTrueOrderByIdAsc();
        int feedsSucceeded = 0;
        int feedsFailed = 0;
        int itemsFetched = 0;
        int newArticles = 0;
        List<FeedFailure> failures = new ArrayList<>();
        Set<String> knownKeys = new HashSet<>();
        int maxItemsPerFeed = properties.ingestion().maxItemsPerFeed();

        for (FeedEntity feed : feeds) {
            try {
                byte[] body = feedFetcher.fetch(feed.getUrl());
                List<ParsedFeedItem> items = feedParser.parse(body, maxItemsPerFeed);
                Instant fetchedAt = clock.instant();
                int created = persistNewArticles(feed, items, fetchedAt, knownKeys);
                newArticles += created;
                feed.markFetchSuccess(fetchedAt, "Fetched " + items.size() + " items, " + created + " new");
                feedRepository.save(feed);
                feedsSucceeded++;
                itemsFetched += items.size();
                log.info("feed_ingested feedId={} feed={} items={} newArticles={}",
                        feed.getId(), feed.getName(), items.size(), created);
            } catch (FeedFetchException ex) {
                feedsFailed++;
                recordFailure(feed, ex.getMessage(), failures);
            } catch (RuntimeException ex) {
                feedsFailed++;
                log.error("feed_ingestion_error feedId={} feed={}", feed.getId(), feed.getName(), ex);
                recordFailure(feed, "Unexpected error while ingesting feed: " + FeedFetchException.conciseMessage(ex), failures);
            }
        }

        IngestionReport report = new IngestionReport(
                feeds.size(), feedsSucceeded, feedsFailed, itemsFetched, newArticles, failures);
        log.info("ingestion_finished feedsAttempted={} feedsSucceeded={} feedsFailed={} itemsFetched={} newArticles={}",
                report.feedsAttempted(), report.feedsSucceeded(), report.feedsFailed(),
                report.itemsFetched(), report.newArticles());
        return report;
    }

    /**
     * Persists the entries of one feed that are not already known. A feed's batch is
     * checked against existing dedupe keys in one query, and duplicate keys inside the
     * feed or earlier in the same run are skipped before any insert.
     */
    private int persistNewArticles(FeedEntity feed, List<ParsedFeedItem> items, Instant fetchedAt,
                                   Set<String> knownKeys) {
        if (items.isEmpty()) {
            return 0;
        }
        List<PendingArticle> candidates = new ArrayList<>();
        Set<String> batchKeys = new LinkedHashSet<>();
        for (ParsedFeedItem item : items) {
            String dedupeKey = DedupeKeyGenerator.generate(feed.getUrl(), item);
            if (knownKeys.contains(dedupeKey) || !batchKeys.add(dedupeKey)) {
                continue;
            }
            candidates.add(new PendingArticle(item, dedupeKey));
        }
        if (candidates.isEmpty()) {
            return 0;
        }

        Set<String> existingKeys = articleRepository.findByDedupeKeyIn(batchKeys).stream()
                .map(ArticleEntity::getDedupeKey)
                .collect(Collectors.toSet());
        knownKeys.addAll(existingKeys);

        List<ArticleEntity> newArticles = new ArrayList<>();
        for (PendingArticle candidate : candidates) {
            if (existingKeys.contains(candidate.dedupeKey())) {
                continue;
            }
            ParsedFeedItem item = candidate.item();
            newArticles.add(ArticleEntity.create(
                    feed,
                    item.externalId(),
                    candidate.dedupeKey(),
                    item.title(),
                    item.url(),
                    item.author(),
                    item.summary(),
                    item.publishedAt(),
                    fetchedAt));
        }
        if (newArticles.isEmpty()) {
            return 0;
        }
        articleRepository.saveAll(newArticles);
        for (ArticleEntity article : newArticles) {
            knownKeys.add(article.getDedupeKey());
        }
        return newArticles.size();
    }

    private void recordFailure(FeedEntity feed, String rawMessage, List<FeedFailure> failures) {
        String message = Texts.truncateNullable(rawMessage, FeedEntity.MAX_MESSAGE_LENGTH);
        if (message == null) {
            message = "Feed ingestion failed.";
        }
        failures.add(new FeedFailure(feed.getName(), feed.getUrl(), message));
        log.warn("feed_ingestion_failed feedId={} feed={} reason={}", feed.getId(), feed.getName(), message);
        try {
            feed.markFetchError(clock.instant(), message);
            feedRepository.save(feed);
        } catch (RuntimeException saveFailure) {
            log.error("feed_status_update_failed feedId={} feed={}", feed.getId(), feed.getName(), saveFailure);
        }
    }

    private record PendingArticle(ParsedFeedItem item, String dedupeKey) {
    }
}
