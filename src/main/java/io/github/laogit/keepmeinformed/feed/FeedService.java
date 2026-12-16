package io.github.laogit.keepmeinformed.feed;

import io.github.laogit.keepmeinformed.web.error.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.List;

/**
 * Feed registry: list, add and remove the reader's feeds.
 */
@Service
public class FeedService {

    private static final Logger log = LoggerFactory.getLogger(FeedService.class);
    private static final String INVALID_URL_MESSAGE = "url must be a valid http:// or https:// URL with a host, at most "
            + FeedEntity.MAX_URL_LENGTH + " characters.";

    private final FeedRepository feedRepository;
    private final Clock clock;

    public FeedService(FeedRepository feedRepository, Clock clock) {
        this.feedRepository = feedRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public FeedListResponse list() {
        List<FeedResponse> feeds = feedRepository.findAllByOrderByIdAsc().stream()
                .map(FeedResponse::from)
                .toList();
        return new FeedListResponse(feeds);
    }

    /**
     * Validates and registers a feed. Validation happens before any write, so an
     * invalid or duplicate request never leaves a partial row.
     */
    @Transactional
    public FeedResponse create(FeedCreateRequest request) {
        if (request == null) {
            throw ApiException.badRequest("invalid_feed", "A JSON body with name and url is required.");
        }
        String name = validateName(request.name());
        String url = validateUrl(request.url());
        if (feedRepository.existsByUrl(url)) {
            throw ApiException.conflict("feed_already_exists", "A feed with this URL already exists.");
        }
        try {
            FeedEntity saved = feedRepository.saveAndFlush(FeedEntity.create(name, url, clock.instant()));
            log.info("feed_added feedId={} name={}", saved.getId(), saved.getName());
            return FeedResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            // A concurrent request registered the same URL between the check and the insert.
            throw ApiException.conflict("feed_already_exists", "A feed with this URL already exists.");
        }
    }

    /**
     * Deletes a feed. The database cascades the delete to its articles.
     */
    @Transactional
    public void delete(long id) {
        FeedEntity feed = feedRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("feed_not_found", "No feed with id " + id + " was found."));
        feedRepository.delete(feed);
        log.info("feed_deleted feedId={} name={}", feed.getId(), feed.getName());
    }

    private static String validateName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() || name.length() > FeedEntity.MAX_NAME_LENGTH) {
            throw ApiException.badRequest("invalid_feed",
                    "name must be between 1 and " + FeedEntity.MAX_NAME_LENGTH + " characters.");
        }
        return name;
    }

    private static String validateUrl(String rawUrl) {
        String url = rawUrl == null ? "" : rawUrl.trim();
        if (url.isEmpty() || url.length() > FeedEntity.MAX_URL_LENGTH || !isHttpUrlWithHost(url)) {
            throw ApiException.badRequest("invalid_feed", INVALID_URL_MESSAGE);
        }
        return url;
    }

    private static boolean isHttpUrlWithHost(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException ex) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            return false;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return false;
        }
        int port = uri.getPort();
        return port == -1 || (port >= 1 && port <= 65_535);
    }
}
