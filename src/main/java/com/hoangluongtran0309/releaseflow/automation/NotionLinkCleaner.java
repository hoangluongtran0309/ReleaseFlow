package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.configuration.OutboundCalls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Removes the links Notion added to a page ReleaseFlow has just written (ADR-0024, amended
 * 2026-12-31). It reads the page's blocks, and those below a block unless the note says no name
 * Notion may link is there, and sends a block again as it was read, without the link Notion added.
 *
 * <p>A correction trusts the page's last editor to tell whether a person changed the page, so one
 * more write here would hide a person's edit from it. The page is therefore read again right
 * before every write, and the first sign of anybody else's edit ends the step for the whole page.
 * As in a correction, an edit made between that read and the write goes unseen.
 *
 * <p>The step takes at most {@value #MAX_CALLS} calls and one minute, whatever the page. Its
 * outcome is recorded beside the delivery, which stays as it ended.
 */
@Component
class NotionLinkCleaner {

    static final int MAX_CALLS = 40;
    static final Duration MAX_TIME = Duration.ofMinutes(1);
    // No call starts that could end after MAX_TIME, so one call may not take all of it.
    static final Duration MAX_CALL_TIME = Duration.ofSeconds(10);
    // Notion's documented limits on what one block may be sent.
    static final int MAX_TEXTS = 100;

    private static final String ROW = "table_row";
    private static final String TABLE = "table";
    /** The blocks the step repairs. Any other keeps its link, and the result says links remain. */
    static final Set<String> REPAIRED = Set.of("paragraph", "heading_1", "heading_2", "heading_3", "heading_4",
            "bulleted_list_item", "numbered_list_item", "to_do", "quote", ROW);
    // What is below these is another page's, which the delivery didn't write.
    private static final Set<String> OTHER_PAGES = Set.of("child_page", "child_database");

    private static final Logger log = LoggerFactory.getLogger(NotionLinkCleaner.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiVersion;
    private final Duration callTime;
    private final Pace pace;

    @Autowired
    NotionLinkCleaner(
            ObjectMapper objectMapper,
            @Value("${releaseflow.automation.notion.api-base-url}") String apiBaseUrl,
            @Value("${releaseflow.automation.notion.version}") String apiVersion,
            @Value("${releaseflow.automation.timeout}") Duration timeout
    ) {
        this(objectMapper, apiBaseUrl, apiVersion, timeout, new Pace() {
            @Override
            public long nanoTime() {
                return System.nanoTime();
            }

            @Override
            public void sleep(Duration wait) throws InterruptedException {
                Thread.sleep(wait);
            }
        });
    }

    NotionLinkCleaner(ObjectMapper objectMapper, String apiBaseUrl, String apiVersion, Duration timeout, Pace pace) {
        this.objectMapper = objectMapper;
        this.apiVersion = apiVersion;
        this.callTime = timeout.compareTo(MAX_CALL_TIME) < 0 ? timeout : MAX_CALL_TIME;
        this.pace = pace;
        this.restClient = RestClient.builder()
                .baseUrl(apiBaseUrl)
                .requestFactory(OutboundCalls.requestFactory(callTime))
                .build();
    }

    /** The clock the step's minute is measured on, and how it waits when Notion asks it to. */
    interface Pace {

        long nanoTime();

        void sleep(Duration wait) throws InterruptedException;
    }

    /**
     * @param command the delivery as it was carried out, a correction's included
     * @param pageLink the link that delivery recorded
     */
    LinkCleanupResult clean(ActionCommand command, String pageLink) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Notion must not be called inside a database transaction.");
        }
        Optional<String> page = NotionPageLink.pageId(pageLink);
        if (page.isEmpty()) {
            return LinkCleanupResult.linksRemain(0, null, LinkCleanupResult.PAGE_UNKNOWN);
        }
        LinkCleanupResult result = new Step(command, page.get()).run();
        log.info("Removed {} link(s) Notion had added to page {} for release {}{}.", result.removed(), page.get(),
                command.releaseId(), result.reason() == null ? "" : "; links may remain (" + result.reason() + ")");
        return result;
    }

    /** One page's step: what it has read, repaired, and left so far. */
    private final class Step {

        private final String token;
        private final String pageId;
        private final NotionLinks note;
        private final long startedAt = pace.nanoTime();
        private int calls;
        private boolean waited;
        private int removed;
        // Links seen on the page that Notion added and that are still there.
        private int left;
        private String reason;

        private Step(ActionCommand command, String pageId) {
            this.token = command.rawSecret();
            this.pageId = pageId;
            this.note = NotionLinks.of(NotionActionExecutor.sent(command));
        }

        private LinkCleanupResult run() {
            Deque<String> parents = new ArrayDeque<>(List.of(pageId));
            boolean readWhole = false;
            try {
                while (!parents.isEmpty()) {
                    String cursor = null;
                    do {
                        readWhole = false;
                        JsonNode blocks = children(parents.peek(), cursor);
                        cursor = blocks.path("has_more").asBoolean(false)
                                ? blocks.path("next_cursor").asString(null) : null;
                        List<Repair> repairs = new ArrayList<>();
                        for (JsonNode block : blocks.path("results")) {
                            read(block).ifPresent(repairs::add);
                            if (block.path("has_children").asBoolean(false) && mayHoldLinksBelow(block)) {
                                parents.add(block.path("id").asString(""));
                            }
                        }
                        // Counted as left until each is repaired, so a step that stops says so.
                        repairs.forEach(repair -> left += repair.links());
                        readWhole = cursor == null && parents.size() == 1;
                        for (Repair repair : repairs) {
                            repair(repair);
                        }
                    } while (cursor != null);
                    parents.remove();
                }
            } catch (Stopped stopped) {
                return LinkCleanupResult.linksRemain(removed, readWhole && left > 0 ? left : null, stopped.reason);
            }
            return left == 0 ? LinkCleanupResult.clean(removed)
                    : LinkCleanupResult.linksRemain(removed, left, reason);
        }

        /** What to send for the block, or empty when it holds no link of Notion's or keeps it. */
        private Optional<Repair> read(JsonNode block) {
            String type = block.path("type").asString("");
            JsonNode content = block.path(type);
            if (!REPAIRED.contains(type)) {
                int links = 0;
                for (String field : List.of("rich_text", "caption")) {
                    links += addedLinks(content.path(field), null).size();
                }
                leave(links, LinkCleanupResult.OTHER_BLOCK);
                return Optional.empty();
            }
            List<JsonNode> texts = new ArrayList<>();
            if (type.equals(ROW)) {
                content.path("cells").forEach(texts::add);
            } else {
                texts.add(content.path("rich_text"));
            }
            Optional<NotionLinks.Block> written = written(type, texts);
            int links = 0;
            boolean repairable = written.isPresent();
            List<List<Object>> repaired = new ArrayList<>();
            for (JsonNode text : texts) {
                Set<Integer> added = new HashSet<>();
                for (Set<Integer> link : addedLinks(text, written.orElse(null))) {
                    links++;
                    added.addAll(link);
                }
                List<Object> runs = new ArrayList<>();
                for (int index = 0; index < text.size(); index++) {
                    JsonNode run = text.get(index);
                    // A mention or an equation cannot be sent back as it was read.
                    repairable &= run.path("type").asString("").equals("text");
                    runs.add(sent(run, added.contains(index)));
                }
                repairable &= runs.size() <= MAX_TEXTS;
                repaired.add(runs);
            }
            if (links == 0) {
                return Optional.empty();
            }
            if (!repairable) {
                leave(links, LinkCleanupResult.OTHER_BLOCK);
                return Optional.empty();
            }
            if (!editor(block, "created_by").equals(editor(block, "last_edited_by"))) {
                throw new Stopped(LinkCleanupResult.PAGE_CHANGED);
            }
            Map<String, Object> body = Map.of(type, type.equals(ROW)
                    ? Map.of("cells", repaired) : Map.of("rich_text", repaired.getFirst()));
            return Optional.of(new Repair(block.path("id").asString(""), type, body, links, written.get()));
        }

        private boolean mayHoldLinksBelow(JsonNode block) {
            String type = block.path("type").asString("");
            if (type.equals(TABLE)) {
                return note.anyNameInTables();
            }
            if (!REPAIRED.contains(type)) {
                // A callout, for example: its own link stays, but what is inside may be the note's.
                return !OTHER_PAGES.contains(type);
            }
            // A block the note doesn't have, or not by that text, is read: nothing says what is below.
            return written(type, List.of(block.path(type).path("rich_text")))
                    .map(NotionLinks.Block::nameBelow).orElse(true);
        }

        private Optional<NotionLinks.Block> written(String type, List<JsonNode> texts) {
            List<String> plain = texts.stream().map(Step::plain).toList();
            return type.equals(ROW) ? note.row(plain) : note.block(plain.getFirst());
        }

        private void repair(Repair repair) {
            while (true) {
                checkNobodyElseEditedThePage();
                Answer answer = call(HttpMethod.PATCH, "/v1/blocks/{id}", repair.body(), repair.blockId(), null);
                if (answer.mustWait()) {
                    waitFor(answer);
                    // The wait is long enough for a person to edit, so the page is read again.
                    continue;
                }
                if (answer.denied()) {
                    throw new Stopped(LinkCleanupResult.UPDATE_DENIED);
                }
                if (answer.status() >= 500 || answer.status() < 400 && answer.body() == null) {
                    // It may have been saved; sending it again could write over somebody's edit.
                    throw new Stopped(LinkCleanupResult.UNANSWERED);
                }
                if (answer.status() >= 400 || keepsItsLink(answer.body(), repair)) {
                    keepReason(LinkCleanupResult.REFUSED);
                    return;
                }
                removed += repair.links();
                left -= repair.links();
                return;
            }
        }

        private void checkNobodyElseEditedThePage() {
            JsonNode page = get("/v1/pages/{id}", pageId, null);
            String createdBy = editor(page, "created_by");
            String lastEditedBy = editor(page, "last_edited_by");
            if (createdBy.isBlank() || lastEditedBy.isBlank()) {
                throw new Stopped(LinkCleanupResult.UNANSWERED);
            }
            if (!createdBy.equals(lastEditedBy) || page.path("in_trash").asBoolean(false)
                    || page.path("is_archived").asBoolean(false) || page.path("archived").asBoolean(false)) {
                throw new Stopped(LinkCleanupResult.PAGE_CHANGED);
            }
        }

        private JsonNode children(String parent, String cursor) {
            return get(cursor == null ? "/v1/blocks/{id}/children?page_size=100"
                    : "/v1/blocks/{id}/children?page_size=100&start_cursor={cursor}", parent, cursor);
        }

        private JsonNode get(String uri, String id, String cursor) {
            while (true) {
                Answer answer = call(HttpMethod.GET, uri, null, id, cursor);
                if (answer.mustWait() || answer.status() == 529) {
                    waitFor(answer);
                    continue;
                }
                if (answer.denied()) {
                    throw new Stopped(LinkCleanupResult.READ_DENIED);
                }
                if (answer.status() == 404) {
                    // Gone, or no longer shared with the integration: Notion answers both alike.
                    throw new Stopped(LinkCleanupResult.PAGE_CHANGED);
                }
                if (answer.status() >= 300 || answer.body() == null) {
                    throw new Stopped(LinkCleanupResult.UNANSWERED);
                }
                return answer.body();
            }
        }

        private Answer call(HttpMethod method, String uri, Object body, String id, String cursor) {
            if (calls == MAX_CALLS || timeLeft().compareTo(callTime) < 0) {
                throw new Stopped(LinkCleanupResult.LIMIT_REACHED);
            }
            calls++;
            try {
                RestClient.RequestBodySpec request = restClient.method(method)
                        .uri(uri, cursor == null ? new Object[]{id} : new Object[]{id, cursor})
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Notion-Version", apiVersion);
                if (body != null) {
                    request.body(body);
                }
                ResponseEntity<String> answer = request.retrieve().toEntity(String.class);
                int status = answer.getStatusCode().value();
                return new Answer(status, status < 300 ? json(answer.getBody()) : null, null);
            } catch (RestClientResponseException exception) {
                int status = exception.getStatusCode().value();
                log.warn("Notion answered HTTP {} while links were removed from page {}.", status, pageId);
                HttpHeaders headers = exception.getResponseHeaders();
                return new Answer(status, null, headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER));
            } catch (RestClientException exception) {
                log.warn("Could not reach Notion while links were removed from page {}.", pageId);
                throw new Stopped(LinkCleanupResult.UNANSWERED);
            }
        }

        /** Waits as long as Notion asks, once in the step, and only when another call still fits. */
        private void waitFor(Answer answer) {
            Duration wait = answer.retryAfter();
            if (waited || wait == null || timeLeft().compareTo(wait.plus(callTime)) < 0) {
                throw new Stopped(LinkCleanupResult.UNANSWERED);
            }
            waited = true;
            try {
                pace.sleep(wait);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new Stopped(LinkCleanupResult.UNANSWERED);
            }
        }

        private Duration timeLeft() {
            return MAX_TIME.minusNanos(pace.nanoTime() - startedAt);
        }

        private boolean keepsItsLink(JsonNode block, Repair repair) {
            JsonNode content = block.path(repair.type());
            if (!repair.type().equals(ROW)) {
                return !addedLinks(content.path("rich_text"), repair.written()).isEmpty();
            }
            for (JsonNode cell : content.path("cells")) {
                if (!addedLinks(cell, repair.written()).isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        private void leave(int links, String why) {
            if (links > 0) {
                left += links;
                keepReason(why);
            }
        }

        private void keepReason(String why) {
            if (reason == null) {
                reason = why;
            }
        }

        /** The runs of each link Notion added: one link may span runs of different formatting. */
        private static List<Set<Integer>> addedLinks(JsonNode text, NotionLinks.Block written) {
            List<Set<Integer>> links = new ArrayList<>();
            int index = 0;
            while (index < text.size()) {
                String address = address(text.get(index));
                StringBuilder linked = new StringBuilder();
                Set<Integer> runs = new HashSet<>();
                do {
                    linked.append(text.get(index).path("plain_text").asString(""));
                    runs.add(index);
                    index++;
                } while (address != null && index < text.size() && address.equals(address(text.get(index))));
                if (written == null ? NotionLinks.hasShapeOfAdded(linked.toString(), address)
                        : NotionLinks.added(linked.toString(), address, written)) {
                    links.add(runs);
                }
            }
            return links;
        }

        private static String address(JsonNode run) {
            return run.path("href").asString(null);
        }

        private static String plain(JsonNode text) {
            StringBuilder plain = new StringBuilder();
            text.forEach(run -> plain.append(run.path("plain_text").asString("")));
            return plain.toString();
        }

        // The run as it was read, with its formatting and its own link, and without Notion's. Notion
        // takes a "default" colour that is sent as one somebody chose, and code then loses its red.
        private static Object sent(JsonNode run, boolean withoutLink) {
            Map<String, Object> text = new LinkedHashMap<>();
            text.put("content", run.path("text").path("content").asString(""));
            String link = run.path("text").path("link").path("url").asString(null);
            text.put("link", withoutLink || link == null ? null : Map.of("url", link));
            Map<String, Object> sent = new LinkedHashMap<>();
            sent.put("type", "text");
            sent.put("text", text);
            if (run.path("annotations") instanceof ObjectNode read) {
                ObjectNode annotations = read.deepCopy();
                if ("default".equals(annotations.path("color").asString(""))) {
                    annotations.remove("color");
                }
                sent.put("annotations", annotations);
            }
            return sent;
        }

        private static String editor(JsonNode node, String field) {
            return node.path(field).path("id").asString("");
        }
    }

    private JsonNode json(String body) {
        try {
            JsonNode json = objectMapper.readTree(body == null ? "" : body);
            return json != null && json.isObject() ? json : null;
        } catch (JacksonException exception) {
            return null;
        }
    }

    private record Repair(String blockId, String type, Map<String, Object> body, int links,
                          NotionLinks.Block written) {
    }

    private record Answer(int status, JsonNode body, String retryAfterHeader) {

        /** Notion turned the call away before doing anything, and says when to come back. */
        private boolean mustWait() {
            return status == 429;
        }

        private boolean denied() {
            return status == 401 || status == 403;
        }

        private Duration retryAfter() {
            try {
                return retryAfterHeader == null ? null
                        : Duration.ofSeconds(Integer.parseUnsignedInt(retryAfterHeader.strip()) & 0xFFFFFFFFL);
            } catch (NumberFormatException exception) {
                return null;
            }
        }
    }

    /** Ends the step where it is, for the reason its result gives. */
    private static final class Stopped extends RuntimeException {

        private final String reason;

        private Stopped(String reason) {
            super(reason, null, false, false);
            this.reason = reason;
        }
    }
}
