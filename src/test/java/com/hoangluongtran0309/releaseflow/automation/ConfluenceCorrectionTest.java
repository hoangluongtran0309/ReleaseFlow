package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.audience.MarkdownHtml;
import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.support.ConfluenceStub;
import com.hoangluongtran0309.releaseflow.support.DeadEnds;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A correction of a Confluence page (ADR-0046, amended 2026-12-13, parts 1 and 2): it reads the
 * page the corrected delivery recorded and writes the next version only over the one ReleaseFlow
 * last wrote, against a stand-in that keeps versions as Confluence's v2 API does.
 */
class ConfluenceCorrectionTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ConfluenceStub CONFLUENCE = ConfluenceStub.start();
    private static final String LINK = ConfluenceStub.SITE + "/wiki/spaces/42/pages/" + ConfluenceStub.PAGE_ID;
    private static final Instant CORRECTED_AT = Instant.parse("2026-12-20T08:00:00Z");
    private static final String REASON = "Say <b>every</b> & \"all\".";
    private static final String NOTE = "# Release 1.5.0\n\nThe inbox lists every new change.\n";
    private static final Map<String, String> CONFIGURATION = Map.of(
            ConfluenceSite.KEY, ConfluenceStub.SITE,
            ConfluenceActionExecutor.EMAIL_KEY, "releases@example.com",
            ConfluenceActionExecutor.SPACE_KEY, "42");

    private final ConfluenceActionExecutor executor = executor(CONFLUENCE.baseUrl());
    private final UUID first = UUID.randomUUID();
    private final UUID actionRun = UUID.randomUUID();

    @AfterAll
    static void stopStub() {
        CONFLUENCE.close();
    }

    @BeforeEach
    void resetStub() {
        CONFLUENCE.reset();
    }

    @Test
    void writesTheNextVersionOverTheFirstVersionTheFirstDeliveryCreated() throws Exception {
        firstVersion();

        ActionResult result = executor.execute(command(correctionOf(first, LINK)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(result.externalReference()).isEqualTo(LINK);
        // One read of the page with its storage body, then the next version of the same page.
        assertThat(CONFLUENCE.requests()).extracting(ConfluenceStub.RecordedRequest::method)
                .containsExactly("GET", "PUT");
        ConfluenceStub.RecordedRequest read = CONFLUENCE.requests().getFirst();
        assertThat(read.path()).isEqualTo("/wiki/api/v2/pages/" + ConfluenceStub.PAGE_ID);
        assertThat(read.query()).isEqualTo("body-format=storage");
        JsonNode written = JSON.readTree(CONFLUENCE.requests().getLast().body());
        assertThat(written.path("id").asString()).isEqualTo(ConfluenceStub.PAGE_ID);
        assertThat(written.path("status").asString()).isEqualTo("current");
        assertThat(written.path("title").asString()).isEqualTo("Release 1.5.0 as read");
        assertThat(written.path("version").path("number").asInt()).isEqualTo(2);
        assertThat(written.path("version").path("message").asString())
                .isEqualTo(REASON + " releaseflow-action:" + actionRun);
        assertThat(written.path("body").path("representation").asString()).isEqualTo("storage");
        assertThat(written.path("body").path("value").asString()).isEqualTo(
                "<p>" + CorrectionLine.of("en", CORRECTED_AT, "")
                        + "Say &lt;b&gt;every&lt;/b&gt; &amp; &quot;all&quot;.</p>\n"
                        + MarkdownHtml.render(NOTE) + "\n<!-- releaseflow-action:" + actionRun + " -->");
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);
    }

    @Test
    void writesOverAVersionWhoseMessageNamesTheCorrectedDelivery() throws Exception {
        UUID earlier = UUID.randomUUID();
        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("current", "Release 1.5.0", 2,
                "Earlier. releaseflow-action:" + earlier, "<p>Earlier.</p>"));

        ActionResult result = executor.execute(command(correctionOf(earlier, LINK)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(3);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).message()).endsWith("releaseflow-action:" + actionRun);
    }

    @Test
    void keepsALongestReasonWholeWithTheMarkerWholeAtTheEndOfTheMessage() throws Exception {
        // The longest reason a correction takes: 500 characters, with a line break in it.
        String reason = "R".repeat(250) + "\n" + "S".repeat(249);
        assertThat(reason).hasSize(500);
        firstVersion();

        ActionResult result = executor.execute(command(correctionOf(first, LINK, reason)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        JsonNode written = JSON.readTree(CONFLUENCE.requests().getLast().body());
        String message = written.path("version").path("message").asString();
        assertThat(message).isEqualTo(reason + " releaseflow-action:" + actionRun);
        assertThat(message).hasSize(500 + 1 + "releaseflow-action:".length() + 36);
        // The page body carries the whole reason too, as one paragraph.
        assertThat(written.path("body").path("value").asString())
                .contains("R".repeat(250) + " " + "S".repeat(249) + "</p>");
    }

    @Test
    void escapesTheReasonForStorageFormatAndNotForMarkdown() throws Exception {
        String reason = "Use <b> & keep ]]> as *text* [here](x)";
        firstVersion();

        executor.execute(command(correctionOf(first, LINK, reason)));

        JsonNode written = JSON.readTree(CONFLUENCE.requests().getLast().body());
        String storage = written.path("body").path("value").asString();
        assertThat(storage).startsWith("<p>" + CorrectionLine.of("en", CORRECTED_AT, "")
                + "Use &lt;b&gt; &amp; keep ]]&gt; as *text* [here](x)</p>\n");
        // No CDATA end, no bare markup and no Markdown escape is left of the reason.
        assertThat(storage).doesNotContain("]]>", "<b>", "\\*", "\\[");
        // The version message is plain text: the reason as written.
        assertThat(written.path("version").path("message").asString())
                .isEqualTo(reason + " releaseflow-action:" + actionRun);
    }

    @Test
    void refusesAVersionSomebodyElseSavedAndWritesNothing() {
        firstVersion();
        CONFLUENCE.saveVersionByHand(ConfluenceStub.PAGE_ID, "Fixed a typo.");
        assertRefused(correctionOf(first, LINK), ConfluenceActionExecutor.PAGE_EDITED);

        // A later correction's corrected delivery must be named by the current version.
        UUID earlier = UUID.randomUUID();
        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("current", "Release 1.5.0", 3,
                "releaseflow-action:" + UUID.randomUUID(), "<p>Another run.</p>"));
        assertRefused(correctionOf(earlier, LINK), ConfluenceActionExecutor.PAGE_EDITED);
    }

    @Test
    void treatsAPageThatIsGoneOrNotCurrentAsTakenAway() {
        assertRefused(correctionOf(first, LINK), ConfluenceActionExecutor.PAGE_EDITED);

        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("trashed", "Release 1.5.0", 1, "", ""));
        assertRefused(correctionOf(first, LINK), ConfluenceActionExecutor.PAGE_EDITED);
    }

    @Test
    void recognisesAVersionThisActionRunAlreadyWroteAsAWriteThatLanded() {
        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("current", "Release 1.5.0", 2,
                REASON + " releaseflow-action:" + actionRun, "<p>Ours.</p>"));

        ActionResult result = executor.execute(command(correctionOf(first, LINK)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(result.externalReference()).isEqualTo(LINK);
        assertThat(CONFLUENCE.requests()).extracting(ConfluenceStub.RecordedRequest::method).containsExactly("GET");
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void failsAReadTheTokenMayNotMakeAsRejected(int status) {
        firstVersion();
        CONFLUENCE.failReads(status);
        assertRefused(correctionOf(first, LINK), ConfluenceActionExecutor.REJECTED);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 429, 500, 503})
    void failsAnyOtherReadThatFailsSinceItWroteNothing(int status) {
        firstVersion();
        CONFLUENCE.failReads(status);
        assertRefused(correctionOf(first, LINK), ActionResult.CORRECTION_READ_FAILED);
    }

    @Test
    void failsAReadThatNeverLeftOrAnsweredNoPage() {
        assertThat(executor("http://127.0.0.1:" + DeadEnds.closedPort()).execute(command(correctionOf(first, LINK))))
                .extracting(ActionResult::outcome, ActionResult::errorCode)
                .containsExactly(ExecutionStatus.FAILED, ActionResult.CORRECTION_READ_FAILED);

        // A version number is what the write needs; an answer without one is no page.
        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("current", "Release 1.5.0", 0, "", ""));
        assertRefused(correctionOf(first, LINK), ActionResult.CORRECTION_READ_FAILED);
    }

    @Test
    void endsAWriteConfluenceRefusedForAVersionSavedMeanwhileAsEdited() {
        firstVersion();
        CONFLUENCE.failUpdates(409, false);

        ActionResult result = executor.execute(command(correctionOf(first, LINK)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ConfluenceActionExecutor.PAGE_EDITED);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 413})
    void endsAnyOtherRefusedWriteAsRejected(int status) {
        firstVersion();
        CONFLUENCE.failUpdates(status, false);

        ActionResult result = executor.execute(command(correctionOf(first, LINK)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ConfluenceActionExecutor.REJECTED);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void leavesAWriteThatMayHaveLandedUnknown(int status) {
        firstVersion();
        CONFLUENCE.failUpdates(status, true);

        ActionResult result = executor.execute(command(correctionOf(first, LINK)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
    }

    @Test
    void failsAWriteThatNeverLeft() {
        try (ConfluenceStub stopping = ConfluenceStub.start()) {
            stopping.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("current", "Release 1.5.0", 1, "", ""));
            stopping.stopAfterRead();

            ActionResult result = executor(stopping.baseUrl()).execute(command(correctionOf(first, LINK)));

            assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
        }
    }

    @Test
    void callsNothingWithoutALinkToAPage() {
        for (String link : new String[]{null, "", ConfluenceStub.SITE + "/wiki/spaces/42/pages/",
                ConfluenceStub.SITE + "/wiki/spaces/42/pages/65601x", ConfluenceStub.SITE + "/wiki/pages/65601",
                ConfluenceStub.SITE + "/wiki/spaces/42/overview"}) {
            ActionResult result = executor.execute(command(correctionOf(first, link)));
            assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(result.errorCode()).isEqualTo(ActionResult.CORRECTION_TARGET_UNKNOWN);
        }
        assertThat(CONFLUENCE.requests()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "  00000000000000000000000000000042  ", "99999999999999999999999999999999"})
    void findsThePageAFirstDeliveryLinkedWhateverSpaceTheSettingAllows(String space) {
        // The space setting takes up to 32 digits, leading zeros and spaces around them included,
        // and the first delivery writes it into the link it records as it was validated.
        Map<String, String> configuration = new HashMap<>(CONFIGURATION);
        configuration.put(ConfluenceActionExecutor.SPACE_KEY, space);

        ActionResult delivered = executor.execute(command(null, configuration));

        assertThat(delivered.externalReference())
                .isEqualTo(ConfluenceStub.SITE + "/wiki/spaces/" + space.strip() + "/pages/" + ConfluenceStub.PAGE_ID);
        ConfluencePageLink link = ConfluencePageLink.of(ConfluenceStub.SITE, delivered.externalReference());
        assertThat(link.kind()).isEqualTo(ConfluencePageLink.Kind.PAGE);
        assertThat(link.pageId()).isEqualTo(ConfluenceStub.PAGE_ID);

        ActionResult corrected = executor.execute(command(correctionOf(first, delivered.externalReference()),
                configuration));
        assertThat(corrected.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);
    }

    @Test
    void callsNothingForAPageOnAnotherSiteThanTheActions() {
        ActionResult result = executor.execute(command(
                correctionOf(first, "https://other.atlassian.net/wiki/spaces/42/pages/" + ConfluenceStub.PAGE_ID)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(ActionResult.CORRECTION_TARGET_OTHER_SITE);
        assertThat(CONFLUENCE.requests()).isEmpty();
    }

    @Test
    void correctsAPageOnTheSameSiteWrittenInAnotherCaseOrWithATrailingSlash() {
        firstVersion();
        Map<String, String> configuration = new HashMap<>(CONFIGURATION);
        configuration.put(ConfluenceSite.KEY, "HTTPS://ACME.Atlassian.net//");

        ActionResult result = executor.execute(command(correctionOf(first, LINK), configuration));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);
    }

    @Test
    void writesTheLineAsOneEscapedParagraph() {
        assertThat(ConfluenceActionExecutor.paragraph("A <b>&\"'\r\nB"))
                .isEqualTo("<p>A &lt;b&gt;&amp;&quot;&#39; B</p>");
    }

    @Test
    void stillCreatesAPageForAFirstDelivery() {
        ActionResult result = executor.execute(command(null));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(CONFLUENCE.requests()).extracting(ConfluenceStub.RecordedRequest::method).containsExactly("POST");
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(1);
    }

    private void assertRefused(ActionCommand.Correction correction, String errorCode) {
        int before = version();

        ActionResult result = executor.execute(command(correction));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(errorCode);
        assertThat(CONFLUENCE.requests()).extracting(ConfluenceStub.RecordedRequest::method).doesNotContain("PUT");
        assertThat(version()).isEqualTo(before);
    }

    // The page's version now, or 0 when there is no page.
    private static int version() {
        ConfluenceStub.Page page = CONFLUENCE.page(ConfluenceStub.PAGE_ID);
        return page == null ? 0 : page.version();
    }

    // Version 1, as the first delivery's create left it: no message.
    private void firstVersion() {
        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID, new ConfluenceStub.Page("current", "Release 1.5.0 as read", 1, "",
                "<p>The inbox lists new changes.</p>"));
    }

    private ActionCommand.Correction correctionOf(UUID corrected, String link) {
        return correctionOf(corrected, link, REASON);
    }

    private ActionCommand.Correction correctionOf(UUID corrected, String link, String reason) {
        return new ActionCommand.Correction(corrected, "End users", 2, reason, CORRECTED_AT, first, NOTE, null, null,
                link);
    }

    private ActionCommand command(ActionCommand.Correction correction) {
        return command(correction, CONFIGURATION);
    }

    private ActionCommand command(ActionCommand.Correction correction, Map<String, String> configuration) {
        return new ActionCommand(actionRun, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "1.5.0",
                "End users", "en", NOTE, configuration, "confluence-api-token", correction);
    }

    private static ConfluenceActionExecutor executor(String baseUrl) {
        return new ConfluenceActionExecutor(new ObjectMapper(), new ConfluenceSite(), baseUrl, Duration.ofSeconds(2));
    }
}
