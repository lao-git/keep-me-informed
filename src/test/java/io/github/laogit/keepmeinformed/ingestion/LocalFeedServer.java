package io.github.laogit.keepmeinformed.ingestion;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tiny loopback HTTP server for ingestion tests. Each instance binds an ephemeral port
 * on 127.0.0.1, so no test ever talks to the internet.
 */
final class LocalFeedServer implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService executor;
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

    LocalFeedServer() {
        try {
            this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        this.executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "test-feed-server");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    String url(String path) {
        return baseUrl() + path;
    }

    int port() {
        return server.getAddress().getPort();
    }

    void route(String path, int status, String body) {
        route(path, status, body.getBytes(StandardCharsets.UTF_8));
    }

    void route(String path, int status, byte[] body) {
        server.createContext(path, exchange -> {
            record(exchange);
            exchange.getResponseHeaders().set("Content-Type", "application/rss+xml; charset=utf-8");
            if (body.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.sendResponseHeaders(status, body.length);
            }
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            } catch (IOException ignored) {
                // The client may have closed the connection early (for example on the body limit).
            }
        });
    }

    void route(String path, HttpHandler handler) {
        server.createContext(path, exchange -> {
            record(exchange);
            handler.handle(exchange);
        });
    }

    void redirect(String path, String location) {
        server.createContext(path, exchange -> {
            record(exchange);
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
    }

    List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    private void record(HttpExchange exchange) {
        Headers headers = exchange.getRequestHeaders();
        Map<String, String> flattened = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            List<String> values = entry.getValue();
            flattened.put(entry.getKey().toLowerCase(Locale.ROOT),
                    values == null || values.isEmpty() ? "" : values.get(0));
        }
        requests.add(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), flattened));
    }

    /**
     * Returns a loopback URL whose port was just released, so connecting to it fails
     * immediately with a connection error.
     */
    static String closedPortUrl() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/feed.xml";
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    record RecordedRequest(String method, String path, Map<String, String> headers) {
    }
}
