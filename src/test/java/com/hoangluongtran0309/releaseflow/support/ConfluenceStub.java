package com.hoangluongtran0309.releaseflow.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A local HTTP server standing in for Confluence Cloud. An Action still names a real
 * {@code atlassian.net} site, because the site rules are checked before every delivery;
 * the deployment's stand-in base URL is what sends the call here instead.
 *
 * <p>It keeps the pages it created, each at its latest version with that version's message,
 * so a correction can read one and write its next version, as the v2 API does.
 */
public final class ConfluenceStub implements AutoCloseable {

    public static final String SITE = "https://acme.atlassian.net";
    public static final String PAGE_ID = "65601";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Pattern PAGE = Pattern.compile("/wiki/api/v2/pages/(\\d+)");

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Page> pages = new ConcurrentHashMap<>();
    private volatile int status = 200;
    private volatile boolean createWithoutId;
    private volatile Duration delay = Duration.ZERO;
    private volatile String redirectTo;
    private volatile Integer readFailure;
    private volatile Integer updateFailure;
    private volatile boolean updateFailureApplied;
    private volatile boolean stopAfterRead;

    private ConfluenceStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        server.createContext("/", this::handle);
        server.setExecutor(executor);
        server.start();
    }

    public static ConfluenceStub start() {
        return new ConfluenceStub();
    }

    public String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    /** Answers every create with this status; a 200 creates the page. */
    public void respondWith(int status) {
        this.status = status;
    }

    /** Creates the page and answers the create without its ID. */
    public void createWithoutId() {
        createWithoutId = true;
    }

    public void delay(Duration delay) {
        this.delay = delay;
    }

    public void redirectTo(String location) {
        redirectTo = location;
    }

    /** A page as it is now, or null when there is none. */
    public Page page(String id) {
        return pages.get(id);
    }

    /** Puts a page in place, as if it had been saved so. */
    public void putPage(String id, Page page) {
        pages.put(id, page);
    }

    /** A person saves the next version of a page, with this message. */
    public void saveVersionByHand(String id, String message) {
        pages.computeIfPresent(id, (key, page) -> new Page(page.status(), page.title(), page.version() + 1,
                message, page.storage() + "<p>Edited by hand.</p>"));
    }

    public void deletePage(String id) {
        pages.remove(id);
    }

    /** Answers every read of a page with this status. */
    public void failReads(int status) {
        readFailure = status;
    }

    /** Answers every write of a page's version with this status, after saving it when {@code applied}. */
    public void failUpdates(int status, boolean applied) {
        updateFailure = status;
        updateFailureApplied = applied;
    }

    public void allowUpdates() {
        updateFailure = null;
    }

    /** Stops listening once it has answered a read, so the write behind it is refused at connect. */
    public void stopAfterRead() {
        stopAfterRead = true;
    }

    public void reset() {
        requests.clear();
        pages.clear();
        status = 200;
        createWithoutId = false;
        delay = Duration.ZERO;
        redirectTo = null;
        readFailure = null;
        updateFailure = null;
        updateFailureApplied = false;
        stopAfterRead = false;
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        requests.add(new RecordedRequest(
                method,
                path,
                exchange.getRequestURI().getRawQuery(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                body
        ));
        try {
            Thread.sleep(delay);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return;
        }
        if (redirectTo != null) {
            exchange.getResponseHeaders().add("Location", redirectTo);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
            return;
        }
        Matcher page = PAGE.matcher(path);
        if (page.matches() && "GET".equals(method)) {
            read(exchange, page.group(1));
        } else if (page.matches() && "PUT".equals(method)) {
            update(exchange, page.group(1), body);
        } else {
            create(exchange, body);
        }
    }

    private void create(HttpExchange exchange, String body) throws IOException {
        if (status == 200) {
            JsonNode request = OBJECT_MAPPER.readTree(body);
            pages.put(PAGE_ID, new Page("current", request.path("title").asString(""), 1, "",
                    request.path("body").path("value").asString("")));
        }
        send(exchange, status, status != 200
                ? "{\"errors\":[{\"status\":" + status + "}]}"
                : createWithoutId
                        ? "{\"title\":\"Release v1.2.0\"}"
                        : "{\"id\":\"" + PAGE_ID + "\",\"title\":\"Release v1.2.0\"}");
    }

    private void read(HttpExchange exchange, String id) throws IOException {
        Integer failure = readFailure;
        Page current = pages.get(id);
        if (failure != null || current == null) {
            send(exchange, failure == null ? 404 : failure, "{\"errors\":[]}");
            return;
        }
        if (stopAfterRead) {
            exchange.getResponseHeaders().add("Connection", "close");
        }
        send(exchange, 200, OBJECT_MAPPER.writeValueAsString(current.json(id)));
        if (stopAfterRead) {
            server.stop(0);
        }
    }

    private void update(HttpExchange exchange, String id, String body) throws IOException {
        JsonNode request = OBJECT_MAPPER.readTree(body);
        Page current = pages.get(id);
        Page next = current == null ? null : new Page(
                request.path("status").asString(""),
                request.path("title").asString(""),
                request.path("version").path("number").asInt(),
                request.path("version").path("message").asString(""),
                request.path("body").path("value").asString(""));
        Integer failure = updateFailure;
        if (failure != null) {
            if (updateFailureApplied && next != null) {
                pages.put(id, next);
            }
            send(exchange, failure, "{\"errors\":[]}");
            return;
        }
        if (current == null) {
            send(exchange, 404, "{\"errors\":[]}");
            return;
        }
        if (next.version() != current.version() + 1) {
            send(exchange, 409, "{\"errors\":[{\"status\":409,\"title\":\"Version must be incremented\"}]}");
            return;
        }
        pages.put(id, next);
        send(exchange, 200, OBJECT_MAPPER.writeValueAsString(next.json(id)));
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    public record RecordedRequest(String method, String path, String query, String authorization, String body) {
    }

    /** One page at its latest version: whether it is current, its title, and that version's message and body. */
    public record Page(String status, String title, int version, String message, String storage) {

        private Map<String, Object> json(String id) {
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("id", id);
            page.put("status", status);
            page.put("title", title);
            page.put("version", Map.of("number", version, "message", message));
            page.put("body", Map.of("storage", Map.of("representation", "storage", "value", storage)));
            return page;
        }
    }
}
