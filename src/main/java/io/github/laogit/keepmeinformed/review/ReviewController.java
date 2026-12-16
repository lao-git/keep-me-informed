package io.github.laogit.keepmeinformed.review;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reviews")
public class ReviewController {

    private final ReviewService reviewService;

    public ReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    /**
     * Re-reviews every stored article against the current interest profile and returns
     * the pass report. Synchronous so the dashboard can show the outcome immediately;
     * no request body is required.
     */
    @PostMapping("/rerun")
    public ReviewReport rerun() {
        return reviewService.reviewAll();
    }
}
