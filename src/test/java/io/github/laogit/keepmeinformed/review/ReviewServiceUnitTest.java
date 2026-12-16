package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.article.ArticleEntity;
import io.github.laogit.keepmeinformed.article.ArticleRepository;
import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.profile.InterestProfileEntity;
import io.github.laogit.keepmeinformed.profile.InterestProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Fast unit tests for {@link ReviewService} orchestration: which articles are selected,
 * profile/fallback interests, per-article failure isolation and the run lock. Database
 * persistence and the real engines are covered by the Spring integration tests.
 */
class ReviewServiceUnitTest {

    private static final Instant NOW = Instant.parse("2026-04-01T10:00:00Z");

    private ArticleRepository articleRepository;
    private InterestProfileRepository profileRepository;
    private ReviewWriter writer;
    private KmiProperties properties;
    private Clock clock;

    @BeforeEach
    void setUp() {
        articleRepository = mock(ArticleRepository.class);
        profileRepository = mock(InterestProfileRepository.class);
        writer = mock(ReviewWriter.class);
        properties = ReviewTestFixtures.properties(KmiProperties.Review.Mode.AUTO);
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        when(profileRepository.findWithInterestsById(InterestProfileEntity.SINGLETON_ID)).thenReturn(Optional.empty());
    }

    private ReviewService service(ReviewRouter router) {
        return new ReviewService(articleRepository, profileRepository, properties, router, writer, clock);
    }

    private static ReviewResult sampleResult() {
        return new ReviewResult(Category.TECHNOLOGY, List.of("AI"), 50, 40,
                "Summary.", "Relevance rationale.", "Impact rationale.", ReviewEngineType.HEURISTIC, null);
    }

    private static ArticleEntity article(long id, String title) {
        ArticleEntity article = mock(ArticleEntity.class);
        when(article.getId()).thenReturn(id);
        when(article.getTitle()).thenReturn(title);
        when(article.getSourceName()).thenReturn("Test Feed");
        when(article.getUrl()).thenReturn("https://example.test/articles/" + id);
        when(article.getAuthor()).thenReturn("Reporter");
        when(article.getSummary()).thenReturn("Excerpt for " + title);
        when(article.getPublishedAt()).thenReturn(Instant.parse("2026-03-31T09:00:00Z"));
        return article;
    }

    // --------------------------------------------------------------- selection

    @Test
    void reviewPendingSelectsPendingAndFailedStatusesOnly() {
        when(articleRepository.findByReviewStatusIn(any())).thenReturn(List.of());
        ReviewService service = service(input -> sampleResult());

        ReviewReport report = service.reviewPending();

        assertThat(report).isEqualTo(ReviewReport.empty());
        verify(articleRepository).findByReviewStatusIn(argThat(statuses ->
                statuses.size() == 2
                        && statuses.contains(ReviewStatus.PENDING)
                        && statuses.contains(ReviewStatus.FAILED)
                        && !statuses.contains(ReviewStatus.REVIEWED)));
        verify(articleRepository, never()).findAllWithFeed();
    }

    @Test
    void reviewAllSelectsEveryArticle() {
        when(articleRepository.findAllWithFeed()).thenReturn(List.of());
        ReviewService service = service(input -> sampleResult());

        ReviewReport report = service.reviewAll();

        assertThat(report).isEqualTo(ReviewReport.empty());
        verify(articleRepository).findAllWithFeed();
        verify(articleRepository, never()).findByReviewStatusIn(any());
    }

    @Test
    void configInterestsAreUsedWhenTheProfileRowIsMissing() {
        ArticleEntity article = article(1L, "Title");
        when(articleRepository.findAllWithFeed()).thenReturn(List.of(article));
        when(writer.applyReview(anyLong(), any(ReviewResult.class), any(Instant.class))).thenReturn(true);
        AtomicReference<ReviewInput> seen = new AtomicReference<>();
        ReviewService service = service(input -> {
            seen.set(input);
            return sampleResult();
        });

        ReviewReport report = service.reviewAll();

        assertThat(report).isEqualTo(new ReviewReport(1, 1, 0, 0));
        assertThat(seen.get().title()).isEqualTo("Title");
        assertThat(seen.get().source()).isEqualTo("Test Feed");
        assertThat(seen.get().url()).isEqualTo("https://example.test/articles/1");
        assertThat(seen.get().author()).isEqualTo("Reporter");
        assertThat(seen.get().excerpt()).isEqualTo("Excerpt for Title");
        assertThat(seen.get().publishedAt()).isEqualTo(Instant.parse("2026-03-31T09:00:00Z"));
        assertThat(seen.get().interests()).containsExactly("artificial intelligence", "world affairs");
        verify(writer).applyReview(eq(1L), eq(sampleResult()), eq(NOW));
    }

    @Test
    void storedProfileInterestsTakePriorityOverConfig() {
        InterestProfileEntity profile = InterestProfileEntity.create(List.of("sports", "music"), NOW);
        when(profileRepository.findWithInterestsById(InterestProfileEntity.SINGLETON_ID)).thenReturn(Optional.of(profile));
        ArticleEntity article = article(1L, "Title");
        when(articleRepository.findAllWithFeed()).thenReturn(List.of(article));
        when(writer.applyReview(anyLong(), any(ReviewResult.class), any(Instant.class))).thenReturn(true);
        AtomicReference<ReviewInput> seen = new AtomicReference<>();
        ReviewService service = service(input -> {
            seen.set(input);
            return sampleResult();
        });

        service.reviewAll();

        assertThat(seen.get().interests()).containsExactly("sports", "music");
    }

    // -------------------------------------------------------------- failures

    @Test
    void badArticlesDoNotAbortThePassAndSafeErrorsAreRecorded() {
        ArticleEntity runtimeBad = article(1L, "Runtime bad");
        ArticleEntity engineBad = article(2L, "Engine bad");
        ArticleEntity fallbackGood = article(3L, "Fallback good");
        when(articleRepository.findByReviewStatusIn(any())).thenReturn(List.of(runtimeBad, engineBad, fallbackGood));
        when(writer.applyReview(anyLong(), any(ReviewResult.class), any(Instant.class))).thenReturn(true);
        ReviewResult fallbackResult = sampleResult().withEngine(ReviewEngineType.HEURISTIC_FALLBACK, null);
        ReviewService service = service(input -> switch (input.title()) {
            case "Runtime bad" -> throw new IllegalStateException("boom: internal detail");
            case "Engine bad" -> throw new ReviewEngineException("LLM endpoint returned HTTP 500");
            default -> fallbackResult;
        });

        ReviewReport report = service.reviewPending();

        assertThat(report).isEqualTo(new ReviewReport(3, 1, 2, 1));
        verify(writer).markFailed(1L, "Review failed unexpectedly (internal error).");
        verify(writer).markFailed(2L, "LLM endpoint returned HTTP 500");
        verify(writer).applyReview(eq(3L), eq(fallbackResult), any(Instant.class));
        verify(writer, never()).applyReview(eq(1L), any(), any());
        verify(writer, never()).applyReview(eq(2L), any(), any());
    }

    @Test
    void articleThatDisappearsBeforeApplyCountsAsFailedWithoutMarkingItFailed() {
        ArticleEntity vanished = article(4L, "Vanished");
        when(articleRepository.findAllWithFeed()).thenReturn(List.of(vanished));
        when(writer.applyReview(eq(4L), any(ReviewResult.class), any(Instant.class))).thenReturn(false);
        ReviewService service = service(input -> sampleResult());

        ReviewReport report = service.reviewAll();

        assertThat(report).isEqualTo(new ReviewReport(1, 0, 1, 0));
        verify(writer, never()).markFailed(anyLong(), anyString());
    }

    @Test
    void aFailingMarkFailedDoesNotAbortTheRemainingArticles() {
        ArticleEntity engineBad = article(1L, "Engine bad");
        ArticleEntity good = article(2L, "Good");
        when(articleRepository.findAllWithFeed()).thenReturn(List.of(engineBad, good));
        when(writer.applyReview(eq(2L), any(ReviewResult.class), any(Instant.class))).thenReturn(true);
        doThrow(new IllegalStateException("db blip")).when(writer).markFailed(1L, "Review failed");
        ReviewService service = service(input -> {
            if (input.title().equals("Engine bad")) {
                throw new ReviewEngineException("Review failed");
            }
            return sampleResult();
        });

        ReviewReport report = service.reviewAll();

        assertThat(report).isEqualTo(new ReviewReport(2, 1, 1, 0));
        verify(writer).markFailed(1L, "Review failed");
        verify(writer).applyReview(eq(2L), eq(sampleResult()), eq(NOW));
    }

    @Test
    void heuristicFallbackResultsAreCountedAndOtherEnginesAreNot() {
        ArticleEntity fallbackArticle = article(1L, "Fallback");
        ArticleEntity heuristicArticle = article(2L, "Heuristic");
        ArticleEntity llmArticle = article(3L, "Llm");
        when(articleRepository.findAllWithFeed()).thenReturn(List.of(fallbackArticle, heuristicArticle, llmArticle));
        when(writer.applyReview(anyLong(), any(ReviewResult.class), any(Instant.class))).thenReturn(true);
        ReviewResult fallback = sampleResult().withEngine(ReviewEngineType.HEURISTIC_FALLBACK, null);
        ReviewResult heuristic = sampleResult();
        ReviewResult llm = sampleResult().withEngine(ReviewEngineType.LLM, "fake-model");
        ReviewService service = service(input -> switch (input.title()) {
            case "Fallback" -> fallback;
            case "Heuristic" -> heuristic;
            default -> llm;
        });

        ReviewReport report = service.reviewAll();

        assertThat(report).isEqualTo(new ReviewReport(3, 3, 0, 1));
    }

    // ------------------------------------------------------------------ lock

    @Test
    void concurrentPassesAreSerialisedByTheRunLock() throws Exception {
        ArticleEntity article = article(1L, "Concurrent");
        when(articleRepository.findAllWithFeed()).thenReturn(List.of(article));
        when(writer.applyReview(anyLong(), any(ReviewResult.class), any(Instant.class))).thenReturn(true);
        ReviewResult result = sampleResult();

        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        AtomicInteger activeInRouter = new AtomicInteger();
        AtomicInteger maxActiveInRouter = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();

        ReviewRouter blockingRouter = input -> {
            int current = activeInRouter.incrementAndGet();
            maxActiveInRouter.accumulateAndGet(current, Math::max);
            try {
                if (calls.incrementAndGet() == 1) {
                    firstEntered.countDown();
                    if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                        throw new ReviewEngineException("test latch timed out");
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new ReviewEngineException("interrupted", ex);
            } finally {
                activeInRouter.decrementAndGet();
            }
            return result;
        };
        ReviewService service = service(blockingRouter);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ReviewReport> first = executor.submit(service::reviewAll);
            assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();
            Future<ReviewReport> second = executor.submit(() -> {
                secondStarted.countDown();
                return service.reviewAll();
            });
            assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();

            // Give the second pass time to race ahead if the lock were missing.
            Thread.sleep(250);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(activeInRouter.get()).isEqualTo(1);
            assertThat(maxActiveInRouter.get()).isEqualTo(1);
            assertThat(second.isDone()).isFalse();
            verify(writer, never()).applyReview(anyLong(), any(), any());

            releaseFirst.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(new ReviewReport(1, 1, 0, 0));
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(new ReviewReport(1, 1, 0, 0));
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(calls.get()).isEqualTo(2);
        assertThat(maxActiveInRouter.get()).isEqualTo(1);
        verify(writer, times(2)).applyReview(eq(1L), eq(result), eq(NOW));
    }
}
