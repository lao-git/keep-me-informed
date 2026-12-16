package io.github.laogit.keepmeinformed.ingestion;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeedFetcherTest {

    private static final byte[] RSS = ("<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>T</title>"
            + "<link>https://example.com</link><description>d</description></channel></rss>")
            .getBytes(StandardCharsets.UTF_8);

    @Test
    void fetchesBodyAndSendsExpectedHeaders() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/feed.xml", 200, RSS);

            byte[] body = defaultFetcher().fetch(server.url("/feed.xml"));

            assertThat(body).isEqualTo(RSS);
            assertThat(server.requests()).hasSize(1);
            LocalFeedServer.RecordedRequest request = server.requests().get(0);
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.path()).isEqualTo("/feed.xml");
            assertThat(request.headers().get("user-agent")).isEqualTo(FeedFetcher.USER_AGENT);
            assertThat(request.headers().get("accept"))
                    .contains("application/rss+xml", "application/atom+xml", "application/xml", "text/xml");
        }
    }

    @Test
    void followsRedirects() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/feed.xml", 200, RSS);
            server.redirect("/redirect", server.url("/feed.xml"));

            byte[] body = defaultFetcher().fetch(server.url("/redirect"));

            assertThat(body).isEqualTo(RSS);
            assertThat(server.requests()).extracting(LocalFeedServer.RecordedRequest::path)
                    .containsExactly("/redirect", "/feed.xml");
        }
    }

    @Test
    void rejectsNon2xxResponses() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/missing", 404, "not found");
            server.route("/broken", 500, "server error");
            FeedFetcher fetcher = defaultFetcher();

            assertThatThrownBy(() -> fetcher.fetch(server.url("/missing")))
                    .isInstanceOf(FeedFetchException.class)
                    .hasMessage("Feed returned HTTP 404.");
            assertThatThrownBy(() -> fetcher.fetch(server.url("/broken")))
                    .isInstanceOf(FeedFetchException.class)
                    .hasMessage("Feed returned HTTP 500.");
        }
    }

    @Test
    void reportsConnectionFailure() {
        String closedUrl = LocalFeedServer.closedPortUrl();

        assertThatThrownBy(() -> defaultFetcher().fetch(closedUrl))
                .isInstanceOf(FeedFetchException.class)
                .hasMessage("Could not connect to feed.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://example.com/feed.xml",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "not a url",
            "http://",
            "https:///feed.xml",
            " http://exa mple.com/feed.xml "
    })
    void rejectsNonHttpUrlsWithoutSendingRequests(String url) {
        assertThatThrownBy(() -> defaultFetcher().fetch(url))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageStartingWith("Feed URL");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsMissingUrl(String url) {
        assertThatThrownBy(() -> defaultFetcher().fetch(url))
                .isInstanceOf(FeedFetchException.class)
                .hasMessage("Feed URL is missing.");
    }

    @Test
    void rejectsEmptyResponseBody() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/empty", 200, new byte[0]);

            assertThatThrownBy(() -> defaultFetcher().fetch(server.url("/empty")))
                    .isInstanceOf(FeedFetchException.class)
                    .hasMessage("Feed returned an empty response.");
        }
    }

    @Test
    void stopsReadingWhenBodyExceedsFiveMegabytes() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/huge", exchange -> {
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream output = exchange.getResponseBody()) {
                    byte[] chunk = new byte[64 * 1024];
                    Arrays.fill(chunk, (byte) 'a');
                    for (int i = 0; i < 81; i++) {
                        output.write(chunk);
                    }
                } catch (IOException ignored) {
                    // Expected when the client cancels at the limit.
                }
            });

            assertThatThrownBy(() -> defaultFetcher().fetch(server.url("/huge")))
                    .isInstanceOf(FeedFetchException.class)
                    .hasMessage("Feed response exceeds the 5 MB limit.");
        }
    }

    @Test
    void acceptsBodyExactlyAtFiveMegabytes() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/exact", exchange -> {
                exchange.sendResponseHeaders(200, FeedFetcher.MAX_BODY_BYTES);
                try (OutputStream output = exchange.getResponseBody()) {
                    byte[] chunk = new byte[64 * 1024];
                    Arrays.fill(chunk, (byte) 'a');
                    for (int i = 0; i < FeedFetcher.MAX_BODY_BYTES / chunk.length; i++) {
                        output.write(chunk);
                    }
                }
            });

            byte[] body = defaultFetcher().fetch(server.url("/exact"));

            assertThat(body).hasSize(FeedFetcher.MAX_BODY_BYTES);
        }
    }

    @Test
    void timesOutWhenResponseBodyStalls() {
        CountDownLatch release = new CountDownLatch(1);
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/stall", exchange -> {
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write("partial".getBytes(StandardCharsets.UTF_8));
                    output.flush();
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (IOException ignored) {
                    // Expected when the client gives up.
                }
            });
            FeedFetcher fetcher = fetcher(Duration.ofSeconds(1), Duration.ofMillis(300));

            try {
                long started = System.nanoTime();
                assertThatThrownBy(() -> fetcher.fetch(server.url("/stall")))
                        .isInstanceOf(FeedFetchException.class)
                        .hasMessage("Feed request timed out.");
                long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                assertThat(elapsedMillis).isLessThan(2_000L);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void timesOutWhenResponseHeadersStall() {
        CountDownLatch release = new CountDownLatch(1);
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/stall-headers", exchange -> {
                try {
                    release.await(10, TimeUnit.SECONDS);
                    exchange.sendResponseHeaders(200, -1);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (IOException ignored) {
                    // Expected when the client gives up.
                } finally {
                    exchange.close();
                }
            });
            FeedFetcher fetcher = fetcher(Duration.ofSeconds(1), Duration.ofMillis(300));

            try {
                long started = System.nanoTime();
                assertThatThrownBy(() -> fetcher.fetch(server.url("/stall-headers")))
                        .isInstanceOf(FeedFetchException.class)
                        .hasMessage("Feed request timed out.");
                long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                assertThat(elapsedMillis).isLessThan(2_000L);
            } finally {
                release.countDown();
            }
        }
    }

    private static FeedFetcher defaultFetcher() {
        return fetcher(Duration.ofSeconds(1), Duration.ofSeconds(3));
    }

    private static FeedFetcher fetcher(Duration connectTimeout, Duration requestTimeout) {
        KmiProperties properties = new KmiProperties(
                new KmiProperties.Profile(List.of("technology")),
                new KmiProperties.Ingestion(List.of(), Duration.ofMinutes(15), Duration.ofSeconds(5), 25,
                        connectTimeout, requestTimeout, false),
                new KmiProperties.Review(KmiProperties.Review.Mode.AUTO),
                new KmiProperties.Llm("", "", "", Duration.ofSeconds(2)));
        return new FeedFetcher(properties);
    }
}
