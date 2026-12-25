package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.support.NotionStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A correction of a Notion page (ADR-0046, amended 2026-12-13, parts 1 and 2): it reads the page
 * the corrected delivery recorded and replaces its content only while the integration is still its
 * last editor, against a stand-in that keeps pages as Notion's API does.
 */
@ExtendWith(OutputCaptureExtension.class)
class NotionCorrectionTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final NotionStub NOTION = NotionStub.start();
    private static final String LINK = NotionStub.PAGE_URL;
    private static final Instant CORRECTED_AT = Instant.parse("2026-12-21T08:00:00Z");
    private static final String REASON = "Name the placeholder.";
    private static final String NOTE = "# Release 1.5.0\n\nThe inbox lists every new change.\n";
    // What Notion is sent of it: the page's title already names the release.
    private static final String CONTENT = "The inbox lists every new change.\n";
    private static final String PARENT_PAGE = "1a2b3c4d5e6f4a5b8c9d0e1f2a3b4c5d";
    private static final Map<String, String> CONFIGURATION = Map.of(NotionParentPage.KEY, PARENT_PAGE);

    private final NotionActionExecutor executor = executor(NOTION.baseUrl());
    private final UUID first = UUID.randomUUID();
    private final UUID actionRun = UUID.randomUUID();

    @AfterAll
    static void stopStub() {
        NOTION.close();
    }

    @BeforeEach
    void resetStub() {
        NOTION.reset();
    }

    @Test
    void replacesTheContentOfThePageTheFirstDeliveryCreated() throws Exception {
        created();

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(result.externalReference()).isEqualTo(LINK);
        // One read of the page, then one replacement of its content, both on the pinned version.
        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::method).containsExactly("GET", "PATCH");
        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::path).containsExactly(
                "/v1/pages/" + NotionStub.PAGE_ID, "/v1/pages/" + NotionStub.PAGE_ID + "/markdown");
        assertThat(NOTION.requests()).allSatisfy(request -> {
            assertThat(request.notionVersion()).isEqualTo("2026-03-11");
            assertThat(request.authorization()).isEqualTo("Bearer notion-integration-token");
        });
        JsonNode written = JSON.readTree(NOTION.requests().getLast().body());
        assertThat(written.propertyNames()).containsExactlyInAnyOrder(
                "type", "replace_content", "markdown_version");
        assertThat(written.path("markdown_version").asString()).isEqualTo("v2");
        assertThat(written.path("type").asString()).isEqualTo("replace_content");
        assertThat(written.path("replace_content").propertyNames()).containsExactly("new_str");
        String expected = CorrectionLine.of("en", CORRECTED_AT, REASON) + "\n\n" + CONTENT;
        assertThat(written.path("replace_content").path("new_str").asString()).isEqualTo(expected);
        // No marker is added: Notion keeps none, and the integration's own edit is the check.
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).isEqualTo(expected).doesNotContain("releaseflow-action");
        assertThat(NOTION.page(NotionStub.PAGE_ID).lastEditedBy()).isEqualTo(NotionStub.INTEGRATION);
    }

    @Test
    void replacesAPageTheIntegrationAlreadyCorrected() {
        created();
        executor.execute(command(correctionOf(LINK, REASON)));

        ActionResult result = executor.execute(command(correctionOf(LINK, "Each, not every.")));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).contains("Each, not every.");
    }

    @Test
    void refusesAPageSomebodyElseEditedLastAndWritesNothing() {
        created();
        NOTION.editByHand(NotionStub.PAGE_ID, "Fixed a typo.");

        assertRefused(correctionOf(LINK, REASON), NotionActionExecutor.PAGE_EDITED);
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).isEqualTo("Fixed a typo.");
    }

    @Test
    void treatsAPageThatIsGoneInTheTrashOrArchivedAsTakenAway() {
        created();
        NOTION.trash(NotionStub.PAGE_ID);
        assertRefused(correctionOf(LINK, REASON), NotionActionExecutor.PAGE_EDITED);

        NOTION.reset();
        created();
        NOTION.archive(NotionStub.PAGE_ID);
        assertRefused(correctionOf(LINK, REASON), NotionActionExecutor.PAGE_EDITED);

        NOTION.reset();
        assertRefused(correctionOf(LINK, REASON), NotionActionExecutor.PAGE_EDITED);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void failsAReadTheTokenMayNotMakeAsRejected(int status) {
        created();
        NOTION.failReads(status);

        assertRefused(correctionOf(LINK, REASON), NotionActionExecutor.REJECTED);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 409, 429, 500, 503})
    void failsAnyOtherReadThatFailsSinceItWroteNothing(int status) {
        created();
        NOTION.failReads(status);

        assertRefused(correctionOf(LINK, REASON), ActionResult.CORRECTION_READ_FAILED);
    }

    @Test
    void failsAReadThatNeverLeftOrAnsweredNoPage() {
        ActionResult unreachable = executor("http://127.0.0.1:9").execute(command(correctionOf(LINK, REASON)));
        assertThat(unreachable.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(unreachable.errorCode()).isEqualTo(ActionResult.CORRECTION_READ_FAILED);

        // A page with no editors to compare is not one a correction can judge.
        NOTION.putPage(NotionStub.PAGE_ID, new NotionStub.Page("", "", false, false, "Release 1.5.0"));
        assertRefused(correctionOf(LINK, REASON), ActionResult.CORRECTION_READ_FAILED);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 409, 429})
    void endsAReplacementNotionRefusedAsRejected(int status) {
        created();
        NOTION.failUpdates(status, false);

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(NotionActionExecutor.REJECTED);
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).isEqualTo(NOTE);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 504, 529})
    void leavesAReplacementThatMayHaveLandedUnknown(int status) {
        created();
        NOTION.failUpdates(status, true);

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
    }

    @Test
    void failsAReplacementThatNeverLeft() {
        try (NotionStub stopping = NotionStub.start()) {
            stopping.putPage(NotionStub.PAGE_ID,
                    new NotionStub.Page(NotionStub.INTEGRATION, NotionStub.INTEGRATION, false, false, NOTE));
            stopping.stopAfterRead();

            ActionResult result = executor(stopping.baseUrl()).execute(command(correctionOf(LINK, REASON)));

            assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
        }
    }

    @Test
    void callsNothingWithoutALinkToAPage() {
        for (String link : new String[]{null, "", "https://app.notion.com/p/Release-v1-2-0",
                "https://app.notion.com/p/Release-v1-2-0-d093f1d200464ce78b36e58a3f0d804",
                "https://app.notion.com/p/Releasev120d093f1d200464ce78b36e58a3f0d8043"}) {
            ActionResult result = executor.execute(command(correctionOf(link, REASON)));
            assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(result.errorCode()).isEqualTo(ActionResult.CORRECTION_TARGET_UNKNOWN);
        }
        assertThat(NOTION.requests()).isEmpty();
    }

    @Test
    void correctsAPageWhoseLinkHasTheShapeNotionGaveBefore2026sMove() {
        created();

        ActionResult result = executor.execute(command(correctionOf(
                "https://www.notion.so/Release-v1-2-0-" + NotionStub.PAGE_ID, REASON)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(NOTION.requests().getFirst().path()).isEqualTo("/v1/pages/" + NotionStub.PAGE_ID);
    }

    @Test
    void escapesTheReasonForNotionsMarkdownAsOneParagraph() throws Exception {
        created();
        String reason = "Use *bold* _x_ `code` [a](b) # <b> & ~s~ $x$ {y} |z| ^w\\ end\r\nnext line";

        executor.execute(command(correctionOf(LINK, reason)));

        String written = JSON.readTree(NOTION.requests().getLast().body())
                .path("replace_content").path("new_str").asString();
        assertThat(written).startsWith(CorrectionLine.of("en", CORRECTED_AT, "")
                + "Use \\*bold\\* \\_x\\_ \\`code\\` \\[a\\](b) # \\<b\\> & \\~s\\~ \\$x\\$ \\{y\\} \\|z\\| \\^w\\\\ end"
                + " next line\n\nThe inbox lists");
    }

    @Test
    void escapesEachCharacterNotionsMarkdownSaysToEscapeAndTheUnderscore() {
        assertThat(NotionActionExecutor.escapeLine("\\*~`$[]<>{}|^_")).isEqualTo("\\\\\\*\\~\\`\\$\\[\\]\\<\\>\\{\\}\\|\\^\\_");
        assertThat(NotionActionExecutor.escapeLine("a\r\n\r\nb\nc &_#")).isEqualTo("a b c &\\_#");
        assertThat(NotionActionExecutor.escapeLine("Set DBVAULT_ALLOW_PLAIN_HTTP."))
                .isEqualTo("Set DBVAULT\\_ALLOW\\_PLAIN\\_HTTP.");
    }

    @Test
    void refusesContentOverNotionsRequestLimitBeforeAnyCall() {
        created();
        String large = "x".repeat(NotionActionExecutor.MAX_REQUEST_BYTES);

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON), large));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(NotionActionExecutor.CONTENT_TOO_LARGE);
        assertThat(NOTION.requests()).isEmpty();
    }

    @Test
    void measuresADeliveryAsItIsSentAfterTheEscaping() {
        String fits = "x".repeat(NotionActionExecutor.MAX_CONTENT_BYTES);
        assertThat(executor.execute(command(null, fits)).outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        NOTION.reset();

        // As long as the one that fits, until its last character is escaped.
        ActionResult result = executor.execute(command(null, fits.substring(1) + "$"));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(NotionActionExecutor.CONTENT_TOO_LARGE);
        assertThat(NOTION.requests()).isEmpty();
    }

    @Test
    void measuresACorrectionsRequestAsItIsSentAfterTheEscaping() {
        created();
        executor.execute(command(correctionOf(LINK, REASON), "x"));
        int around = NOTION.requests().getLast().body().getBytes(StandardCharsets.UTF_8).length - 1;
        String fits = "x".repeat(NotionActionExecutor.MAX_REQUEST_BYTES - around);
        assertThat(executor.execute(command(correctionOf(LINK, REASON), fits)).outcome())
                .isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(NOTION.requests().getLast().body().getBytes(StandardCharsets.UTF_8))
                .hasSize(NotionActionExecutor.MAX_REQUEST_BYTES);
        NOTION.reset();
        created();

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON), fits.substring(1) + "<"));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(NotionActionExecutor.CONTENT_TOO_LARGE);
        assertThat(NOTION.requests()).isEmpty();
    }

    @Test
    void refusesContentOverNotionsBlockLimitBeforeAnyCall() {
        created();
        // The correction line is one block, so 5,000 lines of the note are one too many.
        String lines = "- item\n".repeat(NotionActionExecutor.MAX_BLOCKS);

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON), lines));

        assertThat(result.errorCode()).isEqualTo(NotionActionExecutor.CONTENT_TOO_LARGE);
        assertThat(NOTION.requests()).isEmpty();
        // One line fewer fits.
        String fits = "- item\n".repeat(NotionActionExecutor.MAX_BLOCKS - 1);
        assertThat(executor.execute(command(correctionOf(LINK, REASON), fits)).outcome())
                .isEqualTo(ExecutionStatus.SUCCEEDED);
    }

    @Test
    void countsBlocksAsNotionMakesThemOrMore() {
        assertThat(NotionActionExecutor.blocks("# A\n\nText\n\n- one\n- two\n")).isEqualTo(4);
        // A fenced block is one block, whatever it holds.
        assertThat(NotionActionExecutor.blocks("```sql\nSELECT 1;\n\nSELECT 2;\n```\nAfter\n")).isEqualTo(2);
        assertThat(NotionActionExecutor.blocks("~~~\nunclosed\n")).isEqualTo(1);
        assertThat(NotionActionExecutor.blocks("\n\n  \n")).isZero();
    }

    @Test
    void stillCreatesAPageForAFirstDelivery() {
        ActionResult result = executor.execute(command(null));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(result.externalReference()).isEqualTo(LINK);
        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::method).containsExactly("POST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-03-11", "2026-12-01"})
    void namesMarkdownV2InBothWritesWhicheverVersionIsPinned(String version) throws Exception {
        NotionActionExecutor pinned = new NotionActionExecutor(new ObjectMapper(), NOTION.baseUrl(), version,
                Duration.ofSeconds(2));

        assertThat(pinned.execute(command(null)).outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(pinned.execute(command(correctionOf(LINK, REASON))).outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);

        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::method)
                .containsExactly("POST", "GET", "PATCH");
        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::notionVersion).containsOnly(version);
        JsonNode created = JSON.readTree(NOTION.requests().getFirst().body());
        assertThat(created.propertyNames()).containsExactlyInAnyOrder(
                "parent", "properties", "markdown", "markdown_version");
        assertThat(created.path("markdown_version").asString()).isEqualTo("v2");
        assertThat(created.path("markdown").asString()).isEqualTo(CONTENT);
        JsonNode replaced = JSON.readTree(NOTION.requests().getLast().body());
        assertThat(replaced.path("markdown_version").asString()).isEqualTo("v2");
    }

    @Test
    void sendsANoteWrittenByHandAsTextInBothWrites() throws Exception {
        String note = """
                # Release 1.5.0

                Move <file> to $HOME, or \\<file> to \\$HOME. Run `cp <file> $HOME`.

                - One, see ![the inbox](https://example.com/inbox.png) for more
                  - Two
                    - Three
                """;
        String sent = """
                Move \\<file> to \\$HOME, or \\<file> to \\$HOME. Run `cp <file> $HOME`.

                - One, see [the inbox](https://example.com/inbox.png) for more
                  - Two
                    - Three
                """;

        executor.execute(command(null, note));
        executor.execute(command(correctionOf(LINK, "Say <file> and $HOME."), note));

        assertThat(JSON.readTree(NOTION.requests().getFirst().body()).path("markdown").asString()).isEqualTo(sent);
        assertThat(JSON.readTree(NOTION.requests().getLast().body()).path("replace_content").path("new_str").asString())
                .isEqualTo(CorrectionLine.of("en", CORRECTED_AT, "Say \\<file\\> and \\$HOME.") + "\n\n" + sent);
    }

    @Test
    void leavesOutOnlyTheHeadingReleaseFlowWrote() throws Exception {
        for (String heading : List.of("# Release 1.5.0", "# Bản phát hành 1.5.0")) {
            executor.execute(command(null, heading + "\n\n" + CONTENT));
            executor.execute(command(correctionOf(LINK, REASON), heading + "\n\n" + CONTENT));
        }
        assertThat(NOTION.requests()).noneMatch(request -> request.body().contains("# "));

        String byHand = "# What changed for operators\n\n" + CONTENT;
        executor.execute(command(correctionOf(LINK, REASON), byHand));
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).endsWith("\n\n" + byHand);
    }

    @Test
    void logsTheCodesOfNotionsWarningsAndNeverTheirMessages(CapturedOutput output) {
        created();
        NOTION.warnOnUpdates(List.of(
                Map.of("code", "unsupported_tag", "message", "The tag <secret-plan> was saved as text."),
                Map.of("code", "unsupported_tag", "message", "Another <secret-plan>."),
                Map.of("code", "Quote: secret-plan", "message", "")));

        ActionResult result = executor.execute(command(correctionOf(LINK, REASON)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(output).contains("with warnings: unrecognized, unsupported_tag.").doesNotContain("secret-plan");
    }

    private void assertRefused(ActionCommand.Correction correction, String errorCode) {
        ActionResult result = executor.execute(command(correction));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(errorCode);
        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::method).doesNotContain("PATCH");
    }

    // The page as the first delivery's create left it: made, and last edited, by the integration.
    private void created() {
        NOTION.putPage(NotionStub.PAGE_ID,
                new NotionStub.Page(NotionStub.INTEGRATION, NotionStub.INTEGRATION, false, false, NOTE));
    }

    private ActionCommand.Correction correctionOf(String link, String reason) {
        return new ActionCommand.Correction(first, "Contributors", 2, reason, CORRECTED_AT, first, NOTE, null, null,
                link);
    }

    private ActionCommand command(ActionCommand.Correction correction) {
        return command(correction, NOTE);
    }

    private ActionCommand command(ActionCommand.Correction correction, String note) {
        return new ActionCommand(actionRun, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "1.5.0",
                "Contributors", "en", note, CONFIGURATION, "notion-integration-token", correction);
    }

    private static NotionActionExecutor executor(String baseUrl) {
        return new NotionActionExecutor(new ObjectMapper(), baseUrl, "2026-03-11", Duration.ofSeconds(2));
    }
}
