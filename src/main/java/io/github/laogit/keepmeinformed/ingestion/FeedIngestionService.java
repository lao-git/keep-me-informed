package io.github.laogit.keepmeinformed.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Placeholder replaced by the ingestion lane. Kept compiling so the rest of the
 * application can be developed and wired in parallel.
 */
@Service
public class FeedIngestionService {

    private static final Logger log = LoggerFactory.getLogger(FeedIngestionService.class);

    public IngestionReport ingestAll() {
        log.warn("ingestion_not_implemented");
        return IngestionReport.empty();
    }
}
