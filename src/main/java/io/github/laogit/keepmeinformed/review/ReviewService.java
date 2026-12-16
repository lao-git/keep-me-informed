package io.github.laogit.keepmeinformed.review;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Placeholder replaced by the review lane. Kept compiling so the rest of the
 * application can be developed and wired in parallel.
 */
@Service
public class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);

    public ReviewReport reviewPending() {
        log.warn("review_service_not_implemented");
        return ReviewReport.empty();
    }

    public ReviewReport reviewAll() {
        log.warn("review_service_not_implemented");
        return ReviewReport.empty();
    }
}
