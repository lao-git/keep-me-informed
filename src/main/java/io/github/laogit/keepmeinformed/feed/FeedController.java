package io.github.laogit.keepmeinformed.feed;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/feeds")
public class FeedController {

    private final FeedService feedService;

    public FeedController(FeedService feedService) {
        this.feedService = feedService;
    }

    @GetMapping
    public FeedListResponse list() {
        return feedService.list();
    }

    @PostMapping
    public ResponseEntity<FeedResponse> create(@RequestBody(required = false) FeedCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(feedService.create(request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        feedService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
