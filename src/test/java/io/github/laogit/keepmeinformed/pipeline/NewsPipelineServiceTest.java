package io.github.laogit.keepmeinformed.pipeline;

import io.github.laogit.keepmeinformed.ingestion.FeedIngestionService;
import io.github.laogit.keepmeinformed.ingestion.IngestionReport;
import io.github.laogit.keepmeinformed.review.ReviewReport;
import io.github.laogit.keepmeinformed.review.ReviewService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NewsPipelineServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    @Mock
    private FeedIngestionService ingestionService;

    @Mock
    private ReviewService reviewService;

    @Test
    void runsIngestionThenReviewsPendingAndReturnsCombinedReport() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        IngestionReport ingestion = new IngestionReport(5, 4, 1, 80, 12, List.of());
        ReviewReport review = new ReviewReport(12, 11, 1, 0);
        when(ingestionService.ingestAll()).thenReturn(ingestion);
        when(reviewService.reviewPending()).thenReturn(review);
        NewsPipelineService service = new NewsPipelineService(ingestionService, reviewService, clock);

        Optional<PipelineReport> result = service.runIfIdle();

        assertThat(result).isPresent();
        assertThat(result.get().ingestion()).isEqualTo(ingestion);
        assertThat(result.get().review()).isEqualTo(review);
        assertThat(result.get().startedAt()).isEqualTo(NOW);
        assertThat(result.get().finishedAt()).isEqualTo(NOW);
        verify(ingestionService).ingestAll();
        verify(reviewService).reviewPending();
    }

    @Test
    void refusesToStartASecondRunWhileTheFirstIsInFlightAndReleasesTheLock() throws Exception {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(ingestionService.ingestAll()).thenAnswer(invocation -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return IngestionReport.empty();
        });
        when(reviewService.reviewPending()).thenReturn(ReviewReport.empty());
        NewsPipelineService service = new NewsPipelineService(ingestionService, reviewService, clock);

        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Future<Optional<PipelineReport>> first = executor.submit(service::runIfIdle);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            Optional<PipelineReport> second = service.runIfIdle();
            assertThat(second).isEmpty();

            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isPresent();

            // Once the first run finishes the lock is available again.
            assertThat(service.runIfIdle()).isPresent();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
