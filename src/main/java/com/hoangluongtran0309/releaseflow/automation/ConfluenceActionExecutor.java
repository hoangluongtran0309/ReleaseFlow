package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.audience.MarkdownHtml;
import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.configuration.OutboundCalls;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Creates a page in a Confluence Cloud space. The site is the only address an Action
 * carries, so it is checked again here before every delivery; a deployment may send the
 * calls elsewhere for a local stand-in, but the links ReleaseFlow records are always
 * built from the site itself.
 *
 * <p>The page carries a marker naming the Action Run that wrote it. Nothing reads it
 * back — Confluence will happily create a second page with the same title — so it is
 * there to say where a page came from when somebody confirms a repeat.
 *
 * <p>A correction writes a new version of the page the corrected delivery recorded (ADR-0046,
 * amended 2026-12-13, parts 1 and 2): the correction line and the note, with the reason and
 * {@code releaseflow-action:{this action run}} as the version message, which is where
 * Confluence keeps who changed a page and why. It reads the page first and writes only over
 * the version ReleaseFlow last wrote: version 1 of a page the first delivery created, or a
 * version whose message names the corrected delivery. The body's comment is still never read.
 */
@Component
class ConfluenceActionExecutor implements RuleActionExecutor {

    static final String EMAIL_KEY = "email";
    static final String SPACE_KEY = "spaceId";
    static final String PARENT_KEY = "parentPageId";
    static final int MAX_STORAGE_BYTES = 2_000_000;
    static final String CONTENT_TOO_LARGE = "confluence_content_too_large";
    static final String REJECTED = "confluence_rejected";
    static final String CONFIGURATION_INVALID = "confluence_configuration_invalid";
    // A correction's: the page is gone, or somebody saved a version ReleaseFlow did not write.
    static final String PAGE_EDITED = "confluence_page_edited";

    private static final Logger log = LoggerFactory.getLogger(ConfluenceActionExecutor.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final ConfluenceSite sites;
    private final String apiBaseUrl;

    ConfluenceActionExecutor(
            ObjectMapper objectMapper,
            ConfluenceSite sites,
            @Value("${releaseflow.automation.confluence.api-base-url:}") String apiBaseUrl,
            @Value("${releaseflow.automation.timeout}") Duration timeout
    ) {
        this.objectMapper = objectMapper;
        this.sites = sites;
        this.apiBaseUrl = apiBaseUrl == null || apiBaseUrl.isBlank()
                ? null
                : withoutTrailingSlashes(apiBaseUrl.strip());
        JdkClientHttpRequestFactory requestFactory = OutboundCalls.requestFactory(timeout);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public ActionType actionType() {
        return ActionType.CONFLUENCE;
    }

    @Override
    public void validate(Map<String, String> configuration, String rawSecret) {
        target(configuration);
        if (rawSecret == null || rawSecret.isBlank()) {
            throw AutomationActionInvalidException.confluenceTokenRequired();
        }
    }

    @Override
    public ActionResult execute(ActionCommand command) {
        requireNoTransaction();
        final Target target;
        try {
            validate(command.configuration(), command.rawSecret());
            target = target(command.configuration());
        } catch (AutomationActionInvalidException exception) {
            return ActionResult.failed(CONFIGURATION_INVALID);
        }
        if (command.correction() != null) {
            return correct(command, target);
        }
        String storage = MarkdownHtml.render(command.noteContent()) + "\n" + marker(command.actionRunId());
        if (storage.getBytes(StandardCharsets.UTF_8).length > MAX_STORAGE_BYTES) {
            return ActionResult.failed(CONTENT_TOO_LARGE);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("spaceId", target.spaceId());
        body.put("status", "current");
        body.put("title", "Release " + command.releaseVersion());
        if (target.parentPageId() != null) {
            body.put("parentId", target.parentPageId());
        }
        body.put("body", Map.of("representation", "storage", "value", storage));
        try {
            ResponseEntity<String> created = restClient.post()
                    .uri(callAddress(target) + "/wiki/api/v2/pages")
                    .headers(credentials(target, command.rawSecret()))
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);
            if (created.getStatusCode().is2xxSuccessful()) {
                return ActionResult.succeeded(pageUrl(target, created.getBody()));
            }
            // A redirect is not followed, so no page was written wherever it pointed.
            log.warn("Confluence answered HTTP {} for the note of release {}.",
                    created.getStatusCode().value(), command.releaseId());
            return ActionResult.failed(REJECTED);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (exception.getStatusCode().is5xxServerError()) {
                // Confluence may have created the page before it failed to answer.
                log.warn("Confluence answered HTTP {} for the note of release {}.", status, command.releaseId());
                return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
            }
            log.warn("Confluence refused the note of release {} with HTTP {}.", command.releaseId(), status);
            return ActionResult.failed(REJECTED);
        } catch (RestClientException exception) {
            if (OutboundCalls.neverSent(exception)) {
                log.warn("Could not reach Confluence with the note of release {}; nothing was sent.", command.releaseId());
                return ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            }
            // Confluence may have created the page before the connection failed.
            log.warn("Could not reach Confluence with the note of release {}.", command.releaseId());
            return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
        }
    }

    /**
     * Reads the page, then writes its next version only over the one ReleaseFlow last wrote.
     * The read writes nothing, so any failure of it is a failure; what it finds decides, in
     * order: a page that is gone, or not current, was taken away; a version whose message names
     * this action run means its write landed; a version ReleaseFlow did not write was saved by
     * somebody. The write names the next version, so Confluence refuses it with {@code 409} if
     * anybody saved one in between.
     */
    private ActionResult correct(ActionCommand command, Target target) {
        ActionCommand.Correction correction = command.correction();
        Optional<String> pageId = pageId(target, correction.correctedExternalReference());
        if (pageId.isEmpty()) {
            // Nothing says which page the corrected delivery wrote, so nothing is called.
            return ActionResult.failed(ActionResult.CORRECTION_TARGET_UNKNOWN);
        }
        String storage = paragraph(CorrectionLine.of(command.language(), correction.correctedAt(), correction.reason()))
                + "\n" + MarkdownHtml.render(command.noteContent()) + "\n" + marker(command.actionRunId());
        if (storage.getBytes(StandardCharsets.UTF_8).length > MAX_STORAGE_BYTES) {
            return ActionResult.failed(CONTENT_TOO_LARGE);
        }
        String pageAddress = callAddress(target) + "/wiki/api/v2/pages/" + pageId.get();
        final Page page;
        try {
            ResponseEntity<String> read = restClient.get()
                    .uri(pageAddress + "?body-format=storage")
                    .headers(credentials(target, command.rawSecret()))
                    .retrieve()
                    .toEntity(String.class);
            Optional<Page> parsed = read.getStatusCode().is2xxSuccessful() ? page(read.getBody()) : Optional.empty();
            if (parsed.isEmpty()) {
                log.warn("Confluence answered HTTP {} without a page reading page {} for release {}.",
                        read.getStatusCode().value(), pageId.get(), command.releaseId());
                return ActionResult.failed(ActionResult.CORRECTION_READ_FAILED);
            }
            page = parsed.get();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            log.warn("Confluence answered HTTP {} reading page {} for release {}.", status, pageId.get(),
                    command.releaseId());
            if (status == 404) {
                return ActionResult.failed(PAGE_EDITED);
            }
            return ActionResult.failed(status == 401 || status == 403 ? REJECTED : ActionResult.CORRECTION_READ_FAILED);
        } catch (RestClientException exception) {
            log.warn("Could not reach Confluence to read page {} for release {}.", pageId.get(), command.releaseId());
            return ActionResult.failed(ActionResult.CORRECTION_READ_FAILED);
        }
        if (!"current".equals(page.status())) {
            return ActionResult.failed(PAGE_EDITED);
        }
        if (page.message().contains(versionMarker(command.actionRunId()))) {
            return ActionResult.succeeded(correction.correctedExternalReference());
        }
        boolean lastWrittenByUs = (correction.correctsTheFirstDelivery() && page.version() == 1)
                || page.message().contains(versionMarker(correction.correctsActionRunId()));
        if (!lastWrittenByUs) {
            return ActionResult.failed(PAGE_EDITED);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", pageId.get());
        body.put("status", "current");
        body.put("title", page.title());
        body.put("body", Map.of("representation", "storage", "value", storage));
        body.put("version", Map.of(
                "number", page.version() + 1,
                "message", correction.reason() + " " + versionMarker(command.actionRunId())
        ));
        try {
            ResponseEntity<String> updated = restClient.put()
                    .uri(pageAddress)
                    .headers(credentials(target, command.rawSecret()))
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);
            if (updated.getStatusCode().is2xxSuccessful()) {
                return ActionResult.succeeded(correction.correctedExternalReference());
            }
            // A redirect is not followed, so no version was written wherever it pointed.
            log.warn("Confluence answered HTTP {} to version {} of page {} for release {}.",
                    updated.getStatusCode().value(), page.version() + 1, pageId.get(), command.releaseId());
            return ActionResult.failed(REJECTED);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            log.warn("Confluence answered HTTP {} to version {} of page {} for release {}.", status,
                    page.version() + 1, pageId.get(), command.releaseId());
            if (status == 409) {
                // Somebody saved a version between the read and the write.
                return ActionResult.failed(PAGE_EDITED);
            }
            return exception.getStatusCode().is5xxServerError()
                    ? ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN)
                    : ActionResult.failed(REJECTED);
        } catch (RestClientException exception) {
            if (OutboundCalls.neverSent(exception)) {
                log.warn("Could not reach Confluence with version {} of page {} for release {}; nothing was sent.",
                        page.version() + 1, pageId.get(), command.releaseId());
                return ActionResult.failed(ActionResult.DESTINATION_UNREACHABLE);
            }
            // The version may have been saved before the connection failed.
            log.warn("Could not reach Confluence with version {} of page {} for release {}.",
                    page.version() + 1, pageId.get(), command.releaseId());
            return ActionResult.unknown(ActionResult.OUTCOME_UNKNOWN);
        }
    }

    /**
     * The page ID at the end of the link the corrected delivery recorded, which ReleaseFlow
     * built as {@code {site}/wiki/spaces/{space}/pages/{id}}. A link on another site than the
     * action's names no page here.
     */
    static Optional<String> pageId(String site, String link) {
        String prefix = site + "/wiki/spaces/";
        if (link == null || !link.startsWith(prefix)) {
            return Optional.empty();
        }
        int pages = link.lastIndexOf("/pages/");
        if (pages < prefix.length()) {
            return Optional.empty();
        }
        String id = link.substring(pages + "/pages/".length());
        return !id.isEmpty() && isNumeric(id) ? Optional.of(id) : Optional.empty();
    }

    private static Optional<String> pageId(Target target, String link) {
        return pageId(target.site(), link);
    }

    // The page as Confluence's v2 API reads it, with what a correction needs; empty when it is not one.
    private Optional<Page> page(String body) {
        try {
            JsonNode page = objectMapper.readTree(body == null ? "" : body);
            if (page == null || !page.isObject()) {
                return Optional.empty();
            }
            int version = page.path("version").path("number").asInt(0);
            if (version < 1) {
                return Optional.empty();
            }
            return Optional.of(new Page(
                    page.path("status").asString(""),
                    page.path("title").asString(""),
                    version,
                    page.path("version").path("message").asString("")
            ));
        } catch (JacksonException exception) {
            return Optional.empty();
        }
    }

    /** The correction line as one storage-format paragraph; its reason is a person's text. */
    static String paragraph(String text) {
        StringBuilder escaped = new StringBuilder(text.length() + 16);
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            switch (character) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '"' -> escaped.append("&quot;");
                case '\'' -> escaped.append("&#39;");
                case '\r', '\n' -> {
                    if (escaped.isEmpty() || escaped.charAt(escaped.length() - 1) != ' ') {
                        escaped.append(' ');
                    }
                }
                default -> escaped.append(character);
            }
        }
        return "<p>" + escaped + "</p>";
    }

    /** What a version message carries to say which action run wrote it. */
    static String versionMarker(UUID actionRunId) {
        return "releaseflow-action:" + actionRunId;
    }

    private static Consumer<HttpHeaders> credentials(Target target, String token) {
        return headers -> headers.setBasicAuth(target.email(), token, StandardCharsets.UTF_8);
    }

    /** Where the call goes: the site itself, unless the deployment stands in for Confluence. */
    private String callAddress(Target target) {
        return apiBaseUrl == null ? target.site() : apiBaseUrl;
    }

    /** The page as a person would open it, always on the real site. */
    private String pageUrl(Target target, String body) {
        try {
            JsonNode page = objectMapper.readTree(body == null ? "" : body);
            String id = page == null ? "" : page.path("id").asString("");
            return id.isBlank()
                    ? null
                    : target.site() + "/wiki/spaces/" + target.spaceId() + "/pages/" + id;
        } catch (JacksonException exception) {
            return null;
        }
    }

    private Target target(Map<String, String> configuration) {
        return new Target(
                sites.validated(configuration.get(ConfluenceSite.KEY)),
                email(configuration.get(EMAIL_KEY)),
                space(configuration.get(SPACE_KEY)),
                parent(configuration.get(PARENT_KEY))
        );
    }

    private static String email(String value) {
        if (value == null || value.isBlank()) {
            throw AutomationActionInvalidException.confluenceEmailRequired();
        }
        try {
            InternetAddress address = new InternetAddress(value.strip(), true);
            address.validate();
            return address.getAddress();
        } catch (AddressException exception) {
            throw AutomationActionInvalidException.confluenceEmailInvalid();
        }
    }

    private static String space(String value) {
        if (value == null || value.isBlank()) {
            throw AutomationActionInvalidException.confluenceSpaceRequired();
        }
        String identifier = value.strip();
        if (!isNumeric(identifier)) {
            throw AutomationActionInvalidException.confluenceSpaceInvalid();
        }
        return identifier;
    }

    private static String parent(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String identifier = value.strip();
        if (!isNumeric(identifier)) {
            throw AutomationActionInvalidException.confluenceParentInvalid();
        }
        return identifier;
    }

    // Walked rather than matched, so no pattern is ever asked to back-track over a
    // string somebody else chose.
    private static boolean isNumeric(String value) {
        if (value.length() > 32) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        return true;
    }

    private static String withoutTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static String marker(UUID actionRunId) {
        return "<!-- releaseflow-action:" + actionRunId + " -->";
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Confluence must not be called inside a database transaction.");
        }
    }

    /** One Confluence destination, as the Action's configuration describes it. */
    private record Target(String site, String email, String spaceId, String parentPageId) {
    }

    /** A page as a correction reads it: whether it is current, its title, and its latest version. */
    private record Page(String status, String title, int version, String message) {
    }
}
