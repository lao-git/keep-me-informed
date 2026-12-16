package io.github.laogit.keepmeinformed.review;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tiny loopback-only OpenAI-compatible stub built on the JDK HttpServer. It records the
 * requests it receives and replies with whatever status, body and delay a test asks
 * for, so no test ever talks to a real network service.
 */
final class FakeLlmServer implements AutoCloseable {

    record RecordedRequest(String method, String path, String authorization, String accept,
                           String contentType, String body) {
    }

    private record Reply(int status, String body, Duration delay) {
    }

    private final HttpServer server;
    private final ExecutorService executor;
    private final AtomicReference<Reply> reply = new AtomicReference<>(new Reply(200, "{}", Duration.ZERO));
    private final Queue<Reply> queuedReplies = new ConcurrentLinkedQueue<>();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

    private FakeLlmServer() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.server.setExecutor(executor);
        this.server.createContext("/", this::handle);
        this.server.start();
    }

    static FakeLlmServer start() {
        try {
            return new FakeLlmServer();
        } catch (IOException ex) {
            throw new UncheckedIOException("Could not start fake LLM server", ex);
        }
    }

    int port() {
        return server.getAddress().getPort();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    String baseUrl(String path) {
        return baseUrl() + path;
    }

    void respond(int status, String body) {
        reply.set(new Reply(status, body, Duration.ZERO));
    }

    void respondAfter(int status, String body, Duration delay) {
        reply.set(new Reply(status, body, delay));
    }

    /**
     * Queues one reply for the next request. Queued replies take priority over the
     * default reply and are consumed in order, which lets a test make the first article
     * fail and the next one succeed.
     */
    void enqueue(int status, String body) {
        queuedReplies.add(new Reply(status, body, Duration.ZERO));
    }

    List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    RecordedRequest lastRequest() {
        if (requests.isEmpty()) {
            throw new AssertionError("FakeLlmServer received no requests");
        }
        return requests.getLast();
    }

    void reset() {
        requests.clear();
        queuedReplies.clear();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var headers = exchange.getRequestHeaders();
            requests.add(new RecordedRequest(
                    exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(),
                    headers.getFirst("Authorization"),
                    headers.getFirst("Accept"),
                    headers.getFirst("Content-Type"),
                    body));
            Reply current = queuedReplies.poll();
            if (current == null) {
                current = reply.get();
            }
            if (!current.delay().isZero()) {
                try {
                    Thread.sleep(current.delay());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            byte[] bytes = current.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(current.status(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException ignored) {
            // The client may have timed out and closed the connection.
        } finally {
            exchange.close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
