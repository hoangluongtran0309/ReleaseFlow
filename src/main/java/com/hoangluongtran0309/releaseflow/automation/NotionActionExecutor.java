package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.configuration.OutboundCalls;
import com.hoangluongtran0309.releaseflow.release.ReleaseNoteHeading;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Files the release note as a child page under a Notion page an administrator chose.
 * Notion is one known host the deployment configures, so unlike Slack there is no
 * address here that a request could choose: only the parent page and the integration
 * token come from the Action.
 *
 * <p>A correction replaces the content of the page the corrected delivery created (ADR-0046,
 * amended 2026-12-13, parts 1 and 2): the page ID comes from the link it recorded, one read
 * tells whether anybody but the integration edited the page last, and then
 * {@code PATCH /v1/pages/{id}/markdown} with {@code replace_content} writes the correction line
 * and the note. Notion has no version to name in the write, so a person's edit landing between
 * the read and the write is replaced; Notion's page history keeps it.
 *
 * <p>Both writes name Notion-flavored Markdown v2 (ADR-0024, amended 2026-12-24), so they read
 * the same whichever Notion-Version the deployment pins. The page's title names the release, so
 * the heading ReleaseFlow wrote for it is left out of the content.
 */
@Component
class NotionActionExecutor implements RuleActionExecutor {

    static final int MAX_CONTENT_BYTES = 450_000;
    static final String CONTENT_TOO_LARGE = "notion_content_too_large";
    static final String REJECTED = "notion_rejected";
    static final String CONFIGURATION_INVALID = "notion_configuration_invalid";
    static final String PAGE_EDITED = "notion_page_edited";
    // Notion's documented request limit, "500KB overall", applied to the whole body sent.
    static final int MAX_REQUEST_BYTES = 500_000;
    // Notion's documented limit on the blocks markdown may create in one call.
    static final int MAX_BLOCKS = 5_000;

    private static final String MARKDOWN_VERSION = "v2";
    // A warning's code, as Notion documents them. Anything else in its place is not logged.
    private static final Pattern WARNING_CODE = Pattern.compile("[a-z0-9_]{1,64}");

    private static final Logger log = LoggerFactory.getLogger(NotionActionExecutor.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiVersion;

    NotionActionExecutor(
            ObjectMapper objectMapper,
            @Value("${releaseflow.automation.notion.api-base-url}") String apiBaseUrl,
            @Value("${releaseflow.automation.notion.version}") String apiVersion,
            @Value("${releaseflow.automation.timeout}") Duration timeout
    ) {
        this.objectMapper = objectMapper;
        this.apiVersion = apiVersion;
        JdkClientHttpRequestFactory requestFactory = OutboundCalls.requestFactory(timeout);
        this.restClient = RestClient.builder()
                .baseUrl(apiBaseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public ActionType actionType() {
        return ActionType.NOTION;
    }

    @Override
    public void validate(Map<String, String> configuration, String rawSecret) {
        NotionParentPage.normalized(configuration.get(NotionParentPage.KEY));
        if (rawSecret == null || rawSecret.isBlank()) {
            throw AutomationActionInvalidException.notionTokenRequired();
        }
    }

    @Override
    public ActionResult execute(ActionCommand command) {
        requireNoTransaction();
        final String parentPageId;
        try {
            validate(command.configuration(), command.rawSecret());
            parentPageId = NotionParentPage.normalized(command.configuration().get(NotionParentPage.KEY));
        } catch (AutomationActionInvalidException exception) {
            return ActionResult.failed(CONFIGURATION_INVALID);
        }
        if (command.correction() != null) {
            return correct(command);
        }
        String content = sent(command);
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
            return ActionResult.failed(CONTENT_TOO_LARGE);
        }
        Map<String, Object> body = Map.of(
                "parent", Map.of("type", "page_id", "page_id", parentPageId),
                "properties", Map.of(
                        "title", List.of(Map.of("text", Map.of("content", title(command))))),
                "markdown", content,
                "markdown_version", MARKDOWN_VERSION
        );
        // Read before the call, so nothing after it can cast doubt on a page Notion created.
        boolean mayGainLinks = NotionLinks.of(content).anyName();
        try {
            ResponseEntity<String> created = restClient.post()
                    .uri("/v1/pages")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + command.rawSecret())
                    .header("Notion-Version", apiVersion)
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);
            if (created.getStatusCode().is2xxSuccessful()) {
                return ActionResult.succeeded(pageUrl(created.getBody()))
                        .cleaningLinks(mayGainLinks);
            }
            // A redirect is not followed, so no page was written wherever it pointed.
            log.warn("Notion answered HTTP {} for the note of release {}.",
                    created.getStatusCode().value(), command.releaseId());
            return ActionResult.failed(REJECTED);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (exception.getStatusCode().is5xxServerError()) {
                // Notion may have created the page before it failed to answer.
                log.warn("Notion answered HTTP {} for the note of release {}.", status, command.releaseId());
                return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
            }
            log.warn("Notion refused the note of release {} with HTTP {}.", command.releaseId(), status);
            return ActionResult.failed(REJECTED);
        } catch (RestClientException exception) {
            if (OutboundCalls.neverSent(exception)) {
                log.warn("Could not reach Notion with the note of release {}; nothing was sent.", command.releaseId());
                return ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            }
            // Notion may have created the page before the connection failed.
            log.warn("Could not reach Notion with the note of release {}.", command.releaseId());
            return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
        }
    }

    /**
     * Reads the page, then replaces its content only while the integration is still its last
     * editor. The read writes nothing, so any failure of it is a failure; a page that is gone,
     * in the trash, or archived, or that anybody else edited last, is refused with nothing
     * written. A repeat of a write nobody heard about reads the same way and writes the same
     * content again: Notion cannot tell which call wrote it, and the content is the same either
     * way.
     */
    private ActionResult correct(ActionCommand command) {
        ActionCommand.Correction correction = command.correction();
        // Read as the offer read it when the run was created; read again here, so a link changed
        // since cannot point the correction elsewhere. Nothing is called without a page.
        Optional<String> found = NotionPageLink.pageId(correction.correctedExternalReference());
        if (found.isEmpty()) {
            return ActionResult.failed(ActionResult.CORRECTION_TARGET_UNKNOWN);
        }
        String pageId = found.get();
        String content = sent(command);
        Map<String, Object> body = Map.of(
                "type", "replace_content",
                "replace_content", Map.of("new_str", content),
                "markdown_version", MARKDOWN_VERSION
        );
        if (tooLarge(body) || blocks(content) > MAX_BLOCKS) {
            return ActionResult.failed(CONTENT_TOO_LARGE);
        }
        boolean mayGainLinks = NotionLinks.of(content).anyName();
        final Page page;
        try {
            ResponseEntity<String> read = restClient.get()
                    .uri("/v1/pages/{id}", pageId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + command.rawSecret())
                    .header("Notion-Version", apiVersion)
                    .retrieve()
                    .toEntity(String.class);
            Optional<Page> parsed = read.getStatusCode().is2xxSuccessful() ? page(read.getBody()) : Optional.empty();
            if (parsed.isEmpty()) {
                log.warn("Notion answered HTTP {} without a page reading page {} for release {}.",
                        read.getStatusCode().value(), pageId, command.releaseId());
                return ActionResult.failed(ActionResult.CORRECTION_READ_FAILED);
            }
            page = parsed.get();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            log.warn("Notion answered HTTP {} reading page {} for release {}.", status, pageId, command.releaseId());
            if (status == 404) {
                // Gone, or no longer shared with the integration: Notion answers both alike.
                return ActionResult.failed(PAGE_EDITED);
            }
            return ActionResult.failed(status == 401 || status == 403 ? REJECTED : ActionResult.CORRECTION_READ_FAILED);
        } catch (RestClientException exception) {
            log.warn("Could not reach Notion to read page {} for release {}.", pageId, command.releaseId());
            return ActionResult.failed(ActionResult.CORRECTION_READ_FAILED);
        }
        if (page.removed() || !page.lastEditedBy().equals(page.createdBy())) {
            return ActionResult.failed(PAGE_EDITED);
        }
        try {
            ResponseEntity<String> replaced = restClient.patch()
                    .uri("/v1/pages/{id}/markdown", pageId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + command.rawSecret())
                    .header("Notion-Version", apiVersion)
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);
            if (replaced.getStatusCode().is2xxSuccessful()) {
                logWarnings(replaced.getBody(), pageId, command);
                return ActionResult.succeeded(correction.correctedExternalReference())
                        .cleaningLinks(mayGainLinks);
            }
            // A redirect is not followed, so nothing was written wherever it pointed.
            log.warn("Notion answered HTTP {} replacing page {} for release {}.",
                    replaced.getStatusCode().value(), pageId, command.releaseId());
            return ActionResult.failed(REJECTED);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            log.warn("Notion answered HTTP {} replacing page {} for release {}.", status, pageId, command.releaseId());
            // Notion documents that a write may save its change and still answer 503.
            return exception.getStatusCode().is5xxServerError()
                    ? ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN)
                    : ActionResult.failed(REJECTED);
        } catch (RestClientException exception) {
            if (OutboundCalls.neverSent(exception)) {
                log.warn("Could not reach Notion to replace page {} for release {}; nothing was sent.",
                        pageId, command.releaseId());
                return ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            }
            // The content may have been replaced before the connection failed.
            log.warn("Could not reach Notion to replace page {} for release {}.", pageId, command.releaseId());
            return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
        }
    }

    // The page as Notion's read gives it, with what a correction decides on; empty when it is not one.
    private Optional<Page> page(String body) {
        try {
            JsonNode page = objectMapper.readTree(body == null ? "" : body);
            if (page == null || !page.isObject()) {
                return Optional.empty();
            }
            String createdBy = page.path("created_by").path("id").asString("");
            String lastEditedBy = page.path("last_edited_by").path("id").asString("");
            if (createdBy.isBlank() || lastEditedBy.isBlank()) {
                return Optional.empty();
            }
            // 2026-03-11 answers in_trash and is_archived; archived is the older name of in_trash.
            boolean removed = page.path("in_trash").asBoolean(false)
                    || page.path("is_archived").asBoolean(false)
                    || page.path("archived").asBoolean(false);
            return Optional.of(new Page(createdBy, lastEditedBy, removed));
        } catch (JacksonException exception) {
            return Optional.empty();
        }
    }

    /**
     * The Markdown a delivery or a correction writes: the note without the heading the page's title
     * repeats, in v2's syntax, under the correction line when it corrects one. The step that
     * removes Notion's links reads the page against it.
     */
    static String sent(ActionCommand command) {
        String note = NotionMarkdown.of(
                ReleaseNoteHeading.removedFrom(command.noteContent(), command.releaseVersion()));
        ActionCommand.Correction correction = command.correction();
        return correction == null ? note
                : escapeLine(CorrectionLine.of(command.language(), correction.correctedAt(), correction.reason()))
                        + "\n\n" + note;
    }

    // v2 can save a replacement and still say what it changed or ignored. Only the codes are
    // logged: a message may quote the note.
    private void logWarnings(String body, String pageId, ActionCommand command) {
        TreeSet<String> codes = new TreeSet<>();
        try {
            JsonNode answer = objectMapper.readTree(body == null ? "" : body);
            if (answer == null) {
                return;
            }
            for (JsonNode warning : answer.path("warnings")) {
                String code = warning.path("code").asString("");
                codes.add(WARNING_CODE.matcher(code).matches() ? code : "unrecognized");
            }
        } catch (JacksonException exception) {
            // The content was replaced either way.
            return;
        }
        if (!codes.isEmpty()) {
            log.warn("Notion replaced page {} for release {} with warnings: {}.",
                    pageId, command.releaseId(), String.join(", ", codes));
        }
    }

    private boolean tooLarge(Map<String, Object> body) {
        try {
            return objectMapper.writeValueAsBytes(body).length > MAX_REQUEST_BYTES;
        } catch (JacksonException exception) {
            return true;
        }
    }

    /**
     * At least as many blocks as Notion makes of this markdown: every line that is not blank,
     * outside a fenced code block, and one for each fenced block. A paragraph written over two
     * lines is one block, so this counts too many rather than too few.
     */
    static int blocks(String markdown) {
        int blocks = 0;
        String fence = null;
        for (String line : markdown.split("\\R", -1)) {
            String trimmed = line.strip();
            if (fence != null) {
                if (trimmed.startsWith(fence)) {
                    fence = null;
                }
                continue;
            }
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fence = trimmed.substring(0, 3);
                blocks++;
            } else if (!trimmed.isEmpty()) {
                blocks++;
            }
        }
        return blocks;
    }

    /**
     * The correction line as one paragraph of Notion's markdown that reads as written: line
     * breaks become a space, so nothing in it starts another block, and each character Notion's
     * enhanced markdown (v1) says to escape outside code is escaped with a backslash, and so is
     * {@code _}, which it does not list. v2 shows each of them as written too.
     */
    static String escapeLine(String text) {
        StringBuilder escaped = new StringBuilder(text.length() + 16);
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\r' || character == '\n') {
                if (escaped.isEmpty() || escaped.charAt(escaped.length() - 1) != ' ') {
                    escaped.append(' ');
                }
                continue;
            }
            if ("\\*~`$[]<>{}|^_".indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }

    private record Page(String createdBy, String lastEditedBy, boolean removed) {
    }

    /** The page Notion says it created, or nothing: the delivery happened either way. */
    private String pageUrl(String body) {
        try {
            JsonNode page = objectMapper.readTree(body == null ? "" : body);
            String url = page == null ? "" : page.path("url").asString("");
            return url.isBlank() ? null : url;
        } catch (JacksonException exception) {
            return null;
        }
    }

    private static String title(ActionCommand command) {
        return "Release " + command.releaseVersion();
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Notion must not be called inside a database transaction.");
        }
    }
}
