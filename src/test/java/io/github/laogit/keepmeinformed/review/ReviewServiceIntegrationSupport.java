package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.feed.FeedRepository;
import io.github.laogit.keepmeinformed.profile.InterestProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Shared Spring integration-test plumbing for the review pipeline: repository-backed
 * article/feed fixtures, short-transaction assertions and full cleanup. Subclasses add
 * their own {@code @SpringBootTest} configuration.
 */
abstract class ReviewServiceIntegrationSupport {

    protected static final Instant NOW = Instant.parse("2026-04-01T10:00:00Z");

    @Autowired
    protected ReviewService reviewService;
    @Autowired
    protected ArticleRepository articleRepository;
    @Autowired
    protected FeedRepository feedRepository;
    @Autowired
    protected InterestProfileRepository profileRepository;
    @Autowired
    protected PlatformTransactionManager transactionManager;

    protected TransactionTemplate tx;

    @BeforeEach
    void initTransactionTemplate() {
        tx = new TransactionTemplate(transactionManager);
    }

    protected ArticleEntity createArticle(String title, String excerpt) {
        return createArticle(title, excerpt, "Test Feed");
    }

    protected ArticleEntity createArticle(String title, String excerpt, String feedName) {
        String token = UUID.randomUUID().toString();
        return tx.execute(status -> {
            FeedEntity feed = feedRepository.save(FeedEntity.create(
                    feedName, "https://example.test/feed-" + token + ".xml", NOW));
            return articleRepository.save(ArticleEntity.create(
                    feed, "ext-" + token, "dedupe-" + token, title,
                    "https://example.test/articles/" + token, "Reporter", excerpt,
                    NOW.minusSeconds(3600), NOW));
        });
    }

    protected void withArticle(long articleId, Consumer<ArticleEntity> assertions) {
        tx.executeWithoutResult(status -> assertions.accept(articleRepository.findById(articleId).orElseThrow()));
    }

    protected void deleteAllArticlesAndFeeds() {
        tx.executeWithoutResult(status -> {
            articleRepository.deleteAll();
            articleRepository.flush();
            feedRepository.deleteAll();
        });
    }
}
