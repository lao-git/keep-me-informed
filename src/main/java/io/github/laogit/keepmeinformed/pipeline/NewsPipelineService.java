package io.github.laogit.keepmeinformed.pipeline;

import io.github.laogit.keepmeinformed.ingestion.FeedIngestionService;
import io.github.laogit.keepmeinformed.ingestion.IngestionReport;
import io.github.laogit.keepmeinformed.review.ReviewReport;
import io.github.laogit.keepmeinformed.review.ReviewService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Orchestrates a complete refresh: fetch every active feed, then review all pending
 * articles. Only one run may be in flight at a time.
 */
@Service
public class NewsPipelineService {

    private static final Logger log = LoggerFactory.getLogger(NewsPipelineService.class);

    private final FeedIngestionService ingestionService;
    private final ReviewService reviewService;
    private final Clock clock;
    private final ReentrantLock runLock = new ReentrantLock();

    public NewsPipelineService(FeedIngestionService ingestionService, ReviewService reviewService, Clock clock) {
        this.ingestionService = ingestionService;
        this.reviewService = reviewService;
        this.clock = clock;
    }

    /**
     * Runs the pipeline if idle. Returns empty when another run is already in progress.
     */
    public Optional<PipelineReport> runIfIdle() {
        if (!runLock.tryLock()) {
            return Optional.empty();
        }
        try {
            Instant startedAt = clock.instant();
            IngestionReport ingestion = ingestionService.ingestAll();
            ReviewReport review = reviewService.reviewPending();
            Instant finishedAt = clock.instant();
            log.info("pipeline_finished feedsAttempted={} feedsFailed={} newArticles={} reviewed={} reviewFailed={} fallbackUsed={} durationMs={}",
                    ingestion.feedsAttempted(), ingestion.feedsFailed(), ingestion.newArticles(),
                    review.reviewed(), review.failed(), review.fallbackUsed(),
                    finishedAt.toEpochMilli() - startedAt.toEpochMilli());
            return Optional.of(new PipelineReport(startedAt, finishedAt, ingestion, review));
        } finally {
            runLock.unlock();
        }
    }
}
