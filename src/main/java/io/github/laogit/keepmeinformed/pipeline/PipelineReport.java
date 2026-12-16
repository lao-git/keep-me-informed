package io.github.laogit.keepmeinformed.pipeline;

import io.github.laogit.keepmeinformed.ingestion.IngestionReport;
import io.github.laogit.keepmeinformed.review.ReviewReport;

import java.time.Instant;

/**
 * Result of a manual or scheduled "fetch feeds, then review what is pending" run.
 */
public record PipelineReport(
        Instant startedAt,
        Instant finishedAt,
        IngestionReport ingestion,
        ReviewReport review
) {
}
