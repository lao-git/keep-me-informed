package io.github.laogit.keepmeinformed.ingestion;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads feed documents over HTTP(S) with the timeouts and limits from
 * {@link KmiProperties.Ingestion}.
 *
 * <p>Safety properties: only {@code http(s)} URLs with a host are requested, redirects
 * are followed normally (never from HTTPS down to HTTP), only 2xx responses count as
 * success, and the response body is streamed through a hard 5 MB cap so a hostile or
 * broken server cannot exhaust memory. The request timeout covers both waiting for
 * headers and reading the body.</p>
 */
@Component
public class FeedFetcher {

    public static final String USER_AGENT = "KeepMeInformed/0.1 (+https://github.com/lao-git/keep-me-informed)";
    public static final String ACCEPT = "application/rss+xml, application/atom+xml, application/rdf+xml, "
            + "application/xml;q=0.9, text/xml;q=0.8, */*;q=0.1";
    public static final int MAX_BODY_BYTES = 5 * 1024 * 1024;

    private static final byte[] NO_BODY = new byte[0];
    private static final Duration OUTER_TIMEOUT_GRACE = Duration.ofSeconds(1);

    private final HttpClient httpClient;
    private final Duration requestTimeout;

    public FeedFetcher(KmiProperties properties) {
        KmiProperties.Ingestion ingestion = properties.ingestion();
        this.requestTimeout = ingestion.requestTimeout();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(ingestion.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Fetches one feed and returns its raw body.
     *
     * @throws FeedFetchException with a short, user-facing reason when the feed cannot
     *                             be fetched
     */
    public byte[] fetch(String feedUrl) {
        URI uri = parseFeedUri(feedUrl);
        long deadlineNanos = System.nanoTime() + requestTimeout.toNanos();
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(uri)
                    .timeout(requestTimeout)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", ACCEPT)
                    .GET()
                    .build();
        } catch (IllegalArgumentException ex) {
            throw new FeedFetchException("Feed URL is not valid.", ex);
        }

        CompletableFuture<HttpResponse<byte[]>> responseFuture = httpClient.sendAsync(request, info -> {
            int status = info.statusCode();
            if (status >= 200 && status < 300) {
                return new BoundedBodySubscriber(MAX_BODY_BYTES, deadlineNanos);
            }
            return HttpResponse.BodySubscribers.replacing(NO_BODY);
        });

        try {
            HttpResponse<byte[]> response = responseFuture.get(outerTimeoutMillis(), TimeUnit.MILLISECONDS);
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw new FeedFetchException("Feed returned HTTP " + status + ".");
            }
            byte[] body = response.body();
            if (body == null || body.length == 0) {
                throw new FeedFetchException("Feed returned an empty response.");
            }
            return body;
        } catch (TimeoutException ex) {
            responseFuture.cancel(true);
            throw new FeedFetchException("Feed request timed out.", ex);
        } catch (InterruptedException ex) {
            responseFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new FeedFetchException("Feed request was interrupted.", ex);
        } catch (ExecutionException ex) {
            throw translate(ex.getCause());
        } catch (CancellationException ex) {
            throw new FeedFetchException("Feed request was cancelled.", ex);
        }
    }

    private long outerTimeoutMillis() {
        return Math.max(1L, requestTimeout.plus(OUTER_TIMEOUT_GRACE).toMillis());
    }

    private static URI parseFeedUri(String feedUrl) {
        if (feedUrl == null || feedUrl.isBlank()) {
            throw new FeedFetchException("Feed URL is missing.");
        }
        String trimmed = feedUrl.trim();
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw new FeedFetchException("Feed URL is not valid.", ex);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new FeedFetchException("Feed URL must use http or https.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new FeedFetchException("Feed URL must include a host.");
        }
        return uri;
    }

    private static FeedFetchException translate(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof RequestTimedOutException || cause instanceof HttpTimeoutException) {
            return new FeedFetchException("Feed request timed out.", cause);
        }
        if (cause instanceof ResponseTooLargeException) {
            return new FeedFetchException("Feed response exceeds the 5 MB limit.", cause);
        }
        if (cause instanceof ConnectException) {
            return new FeedFetchException("Could not connect to feed.", cause);
        }
        if (cause instanceof UnknownHostException) {
            return new FeedFetchException("Could not resolve the feed host.", cause);
        }
        return new FeedFetchException("Could not fetch feed: " + FeedFetchException.conciseMessage(cause), cause);
    }

    /**
     * Accumulates the response body while enforcing the byte cap and the request
     * deadline. Cancelling the subscription closes the connection promptly when the
     * server sends too much or too slowly.
     */
    private static final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {

        private final int maxBytes;
        private final long deadlineNanos;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final AtomicBoolean finished = new AtomicBoolean();
        private volatile Flow.Subscription subscription;
        private long totalBytes;

        private BoundedBodySubscriber(int maxBytes, long deadlineNanos) {
            this.maxBytes = maxBytes;
            this.deadlineNanos = deadlineNanos;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            long remainingNanos = Math.max(0L, deadlineNanos - System.nanoTime());
            long delayMillis = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos + 999_999L));
            CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS).execute(this::onDeadline);
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (finished.get()) {
                return;
            }
            for (ByteBuffer item : items) {
                int remaining = item.remaining();
                if (totalBytes + remaining > maxBytes) {
                    fail(new ResponseTooLargeException());
                    return;
                }
                byte[] chunk = new byte[remaining];
                item.get(chunk);
                buffer.write(chunk, 0, chunk.length);
                totalBytes += remaining;
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable throwable) {
            if (finished.compareAndSet(false, true)) {
                result.completeExceptionally(throwable);
            }
        }

        @Override
        public void onComplete() {
            if (finished.compareAndSet(false, true)) {
                result.complete(buffer.toByteArray());
            }
        }

        private void onDeadline() {
            fail(new RequestTimedOutException());
        }

        private void fail(Throwable failure) {
            if (finished.compareAndSet(false, true)) {
                // Complete our own future first so the caller always sees this reason,
                // even if cancelling the exchange reports a transport error.
                result.completeExceptionally(failure);
                Flow.Subscription current = subscription;
                if (current != null) {
                    try {
                        current.cancel();
                    } catch (RuntimeException ignored) {
                        // The connection is already being torn down; nothing else to do.
                    }
                }
            }
        }
    }

    private static final class RequestTimedOutException extends RuntimeException {
        private RequestTimedOutException() {
            super("Feed request timed out.");
        }
    }

    private static final class ResponseTooLargeException extends RuntimeException {
        private ResponseTooLargeException() {
            super("Feed response exceeds the 5 MB limit.");
        }
    }
}
