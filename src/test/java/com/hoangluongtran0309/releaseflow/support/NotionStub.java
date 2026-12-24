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
 * A local HTTP server standing in for the Notion API. Automation reaches it by the
 * deployment's own base URL, which a test points here, so no Action ever names it.
 *
 * <p>It keeps the pages it creates, as Notion does, so a correction can read one and replace its
 * content: a page records who created it and who edited it last, and whether it is in the trash
 * or archived. Its URL has the shape Notion answers with today, {@code app.notion.com/p/}, the
 * title, a hyphen, and the page's 32 hexadecimal digits.
 */
public final class NotionStub implements AutoCloseable {

    public static final String PAGE_ID = "d093f1d200464ce78b36e58a3f0d8043";
    public static final String PAGE_URL = "https://app.notion.com/p/Release-v1-2-0-" + PAGE_ID;
    /** The integration the token belongs to, which creates and replaces pages. */
    public static final String INTEGRATION = "6f6c1d70-1f1a-4c1d-9a51-1b2a3c4d5e6f";
    /** Somebody else in the workspace. */
    public static final String PERSON = "45ee8d13-687b-47ce-a5ca-6e2e45548c4b";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern PAGE = Pattern.compile("/v1/pages/([0-9a-fA-F-]+)(/markdown)?");

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Page> pages = new ConcurrentHashMap<>();
    private volatile int status = 200;
    private volatile Duration delay = Duration.ZERO;
    private volatile String redirectTo;
    private volatile int readStatus = 200;
    private volatile int updateStatus = 200;
    private volatile boolean applyRefusedUpdate;
    private volatile boolean stopAfterRead;
    private volatile List<Map<String, String>> warnings = List.of();

    private NotionStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        server.createContext("/", this::handle);
        server.setExecutor(executor);
        server.start();
    }

    public static NotionStub start() {
        return new NotionStub();
    }

    public String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    /** How a create is answered; reads and replacements have their own. */
    public void respondWith(int status) {
        this.status = status;
    }

    public void delay(Duration delay) {
        this.delay = delay;
    }

    public void redirectTo(String location) {
        redirectTo = location;
    }

    public Page page(String id) {
        return pages.get(id);
    }

    public void putPage(String id, Page page) {
        pages.put(id, page);
    }

    /** Somebody else edits the page in Notion. */
    public void editByHand(String id, String markdown) {
        pages.computeIfPresent(id, (key, page) -> new Page(page.createdBy(), PERSON, page.inTrash(),
                page.archived(), markdown));
    }

    public void trash(String id) {
        pages.computeIfPresent(id, (key, page) -> new Page(page.createdBy(), page.lastEditedBy(), true,
                page.archived(), page.markdown()));
    }

    public void archive(String id) {
        pages.computeIfPresent(id, (key, page) -> new Page(page.createdBy(), page.lastEditedBy(), page.inTrash(),
                true, page.markdown()));
    }

    public void deletePage(String id) {
        pages.remove(id);
    }

    public void failReads(int status) {
        readStatus = status;
    }

    /** Answers replacements with this status, having applied them first when {@code applied}. */
    public void failUpdates(int status, boolean applied) {
        updateStatus = status;
        applyRefusedUpdate = applied;
    }

    /** Answers replacements with these warnings, each a code and a message, as v2 does. */
    public void warnOnUpdates(List<Map<String, String>> warnings) {
        this.warnings = warnings;
    }

    public void allowUpdates() {
        updateStatus = 200;
        applyRefusedUpdate = false;
    }

    /** Answers the next read, then stops listening, so the replacement that follows is never sent. */
    public void stopAfterRead() {
        stopAfterRead = true;
    }

    public void reset() {
        requests.clear();
        pages.clear();
        status = 200;
        delay = Duration.ZERO;
        redirectTo = null;
        readStatus = 200;
        updateStatus = 200;
        applyRefusedUpdate = false;
        stopAfterRead = false;
        warnings = List.of();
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
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("Notion-Version"),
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
        if (method.equals("POST") && path.equals("/v1/pages")) {
            create(exchange, body);
        } else if (method.equals("GET") && page.matches() && page.group(2) == null) {
            read(exchange, page.group(1));
        } else if (method.equals("PATCH") && page.matches() && page.group(2) != null) {
            replace(exchange, page.group(1), body);
        } else {
            respond(exchange, 404, error("object_not_found"));
        }
    }

    private void create(HttpExchange exchange, String body) throws IOException {
        if (status != 200) {
            respond(exchange, status, error("validation_error"));
            return;
        }
        String markdown = JSON.readTree(body).path("markdown").asString("");
        pages.put(PAGE_ID, new Page(INTEGRATION, INTEGRATION, false, false, markdown));
        respond(exchange, 200, "{\"object\":\"page\",\"id\":\"" + dashed(PAGE_ID) + "\",\"url\":\"" + PAGE_URL + "\"}");
    }

    private void read(HttpExchange exchange, String id) throws IOException {
        if (readStatus != 200) {
            respond(exchange, readStatus, error("internal_server_error"));
            return;
        }
        Page page = pages.get(id);
        if (page == null) {
            respond(exchange, 404, error("object_not_found"));
            return;
        }
        String json = JSON.writeValueAsString(Map.of(
                "object", "page",
                "id", dashed(id),
                "created_by", Map.of("object", "user", "id", page.createdBy()),
                "last_edited_by", Map.of("object", "user", "id", page.lastEditedBy()),
                "in_trash", page.inTrash(),
                "is_archived", page.archived(),
                "url", PAGE_URL
        ));
        if (stopAfterRead) {
            stopAfterRead = false;
            exchange.getResponseHeaders().add("Connection", "close");
            respond(exchange, 200, json);
            server.stop(0);
            return;
        }
        respond(exchange, 200, json);
    }

    private void replace(HttpExchange exchange, String id, String body) throws IOException {
        Page page = pages.get(id);
        if (page == null) {
            respond(exchange, 404, error("object_not_found"));
            return;
        }
        JsonNode request = JSON.readTree(body);
        String markdown = request.path("replace_content").path("new_str").asString("");
        if (updateStatus == 200 || applyRefusedUpdate) {
            pages.put(id, new Page(page.createdBy(), INTEGRATION, page.inTrash(), page.archived(), markdown));
        }
        if (updateStatus != 200) {
            respond(exchange, updateStatus, error("service_unavailable"));
            return;
        }
        Map<String, Object> answer = new LinkedHashMap<>(Map.of(
                "object", "page_markdown", "id", dashed(id), "markdown", markdown, "truncated", false,
                "unknown_block_ids", List.of()));
        // Notion leaves the field out when there are none.
        if (!warnings.isEmpty()) {
            answer.put("warnings", warnings);
        }
        respond(exchange, 200, JSON.writeValueAsString(answer));
    }

    private static String error(String code) {
        return "{\"object\":\"error\",\"code\":\"" + code + "\"}";
    }

    private static String dashed(String id) {
        if (id.length() != 32) {
            return id;
        }
        return id.substring(0, 8) + "-" + id.substring(8, 12) + "-" + id.substring(12, 16) + "-"
                + id.substring(16, 20) + "-" + id.substring(20);
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] response = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    /** A page as the stand-in keeps it: who made it, who edited it last, and its content. */
    public record Page(String createdBy, String lastEditedBy, boolean inTrash, boolean archived, String markdown) {
    }

    public record RecordedRequest(
            String method,
            String path,
            String authorization,
            String notionVersion,
            String body
    ) {
    }
}
