package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.github.GitHubApiClient;
import com.hoangluongtran0309.releaseflow.github.GitHubRelease;
import com.hoangluongtran0309.releaseflow.github.GitHubReleaseResult;
import com.hoangluongtran0309.releaseflow.project.SourceAccess;
import com.hoangluongtran0309.releaseflow.source.SourceCredentials;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A correction of a GitHub Release (ADR-0046, amended 2026-12-13, parts 1 and 2): it reads the
 * tag's release, writes only over the body the corrected delivery sent, and says what it sent.
 */
class GitHubReleaseCorrectionTest {

    private static final String TOKEN = "github_pat_test-token";
    private static final String TAG = "1.5.0";
    private static final long RELEASE_ID = 42;
    private static final String URL = "https://github.com/acme/releaseflow/releases/tag/1.5.0";
    private static final Instant CORRECTED_AT = Instant.parse("2026-12-19T08:00:00Z");
    private static final String FIRST_NOTE = "# Release 1.5.0\n\nThe inbox lists new changes.\n";
    private static final String NOTE = "# Release 1.5.0\n\nThe inbox lists every new change.\n";

    private final GitHubApiClient gitHub = mock(GitHubApiClient.class);
    private final SourceAccess sources = mock(SourceAccess.class);
    private final GitHubReleaseActionExecutor executor = new GitHubReleaseActionExecutor(gitHub, sources);
    private final UUID first = UUID.randomUUID();
    private final UUID actionRun = UUID.randomUUID();
    private final String firstBody = GitHubReleaseActionExecutor.firstBody(FIRST_NOTE, first);

    @BeforeEach
    void connectTheSource() {
        when(sources.findSole(any(), any(), eq(SourceType.GITHUB))).thenReturn(Optional.of(new SourceCredentials(
                UUID.randomUUID(), SourceType.GITHUB, null, null, null, null, "acme", "releaseflow", null, TOKEN)));
    }

    @Test
    void writesTheLineTheNoteAndTheFirstDeliverysMarkerOverTheBodyTheCorrectedDeliverySent() {
        reads(firstBody, false);
        edits(GitHubReleaseResult.Status.FOUND);
        ActionCommand.Correction correction = correctionOfFirst(GitHubReleaseActionExecutor.sha256(firstBody), null);

        ActionResult result = executor.execute(command(correction));

        String expected = GitHubReleaseActionExecutor.escapeLine(CorrectionLine.of("en", CORRECTED_AT, "Say <b>every</b>."))
                + "\n\n" + NOTE + "\n\n" + GitHubReleaseActionExecutor.marker(first);
        verify(gitHub).updateReleaseBody("acme", "releaseflow", RELEASE_ID, expected, TOKEN);
        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(result.externalReference()).isEqualTo(URL);
        assertThat(result.sentBodySha256()).isEqualTo(GitHubReleaseActionExecutor.sha256(expected));
        // The marker is the first delivery's, never this action run's, so every later correction finds it.
        assertThat(expected).doesNotContain(actionRun.toString())
                .startsWith("Corrected on 19 December 2026: Say \\<b\\>every\\</b\\>.\n\n");
    }

    @Test
    void rebuildsTheBodyOfAFirstDeliveryThatRecordedNoneReadingCarriageReturnsAsNewLines() {
        reads(firstBody.replace("\n", "\r\n"), false);
        edits(GitHubReleaseResult.Status.FOUND);

        ActionResult result = executor.execute(command(correctionOfFirst(null, null)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        verify(gitHub).updateReleaseBody(eq("acme"), eq("releaseflow"), eq(RELEASE_ID), anyString(), eq(TOKEN));
    }

    @Test
    void comparesALaterCorrectionWithTheHashTheCorrectedDeliveryRecorded() {
        String correctedBody = "Corrected on 18 December 2026: Earlier.\n\n" + FIRST_NOTE + "\n\n"
                + GitHubReleaseActionExecutor.marker(first);
        reads(correctedBody, false);
        edits(GitHubReleaseResult.Status.FOUND);
        // The corrected delivery was itself a correction, whose body no rebuild could know.
        ActionCommand.Correction correction = new ActionCommand.Correction(UUID.randomUUID(), "End users", 3,
                "Say <b>every</b>.", CORRECTED_AT, first, FIRST_NOTE, GitHubReleaseActionExecutor.sha256(correctedBody),
                null, URL);

        assertThat(executor.execute(command(correction)).outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
    }

    @Test
    void refusesABodyAPersonEditedAndWritesNothing() {
        reads(firstBody + "\n\nEdited by hand.", false);

        ActionResult result = executor.execute(command(correctionOfFirst(GitHubReleaseActionExecutor.sha256(firstBody),
                null)));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(GitHubReleaseActionExecutor.RELEASE_EDITED);
        assertThat(result.sentBodySha256()).isNull();
        verify(gitHub, never()).updateReleaseBody(anyString(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void refusesABodyWithoutTheFirstDeliverysMarkerAsSomebodyElses() {
        reads("Written by somebody else.", false);

        ActionResult result = executor.execute(command(correctionOfFirst(null, null)));

        assertThat(result.errorCode()).isEqualTo(GitHubReleaseActionExecutor.RELEASE_CONFLICT);
        verify(gitHub, never()).updateReleaseBody(anyString(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void treatsNoReleaseOrADraftAsGone() {
        when(gitHub.releaseByTag("acme", "releaseflow", TAG, TOKEN))
                .thenReturn(new GitHubReleaseResult(GitHubReleaseResult.Status.ABSENT, null));
        assertThat(executor.execute(command(correctionOfFirst(null, null))).errorCode())
                .isEqualTo(GitHubReleaseActionExecutor.RELEASE_MISSING);

        reads(firstBody, true);
        assertThat(executor.execute(command(correctionOfFirst(null, null))).errorCode())
                .isEqualTo(GitHubReleaseActionExecutor.RELEASE_MISSING);
        verify(gitHub, never()).updateReleaseBody(anyString(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void failsAReadThatFailsSinceItWroteNothing() {
        when(gitHub.releaseByTag("acme", "releaseflow", TAG, TOKEN))
                .thenReturn(new GitHubReleaseResult(GitHubReleaseResult.Status.REJECTED, null));
        ActionResult rejected = executor.execute(command(correctionOfFirst(null, null)));
        assertThat(rejected.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(rejected.errorCode()).isEqualTo(GitHubReleaseActionExecutor.REJECTED);

        when(gitHub.releaseByTag("acme", "releaseflow", TAG, TOKEN))
                .thenReturn(new GitHubReleaseResult(GitHubReleaseResult.Status.UNAVAILABLE, null));
        ActionResult unavailable = executor.execute(command(correctionOfFirst(null, null)));
        assertThat(unavailable.outcome()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(unavailable.errorCode()).isEqualTo(GitHubReleaseActionExecutor.UNAVAILABLE);
    }

    @Test
    void recognisesTheBodyThisActionRunAlreadySentAsAWriteThatLanded() {
        ActionCommand.Correction correction = correctionOfFirst(GitHubReleaseActionExecutor.sha256(firstBody), null);
        String landed = GitHubReleaseActionExecutor.correctedBody("en", NOTE, correction);
        reads(landed, false);

        ActionResult result = executor.execute(command(correctionOfFirst(GitHubReleaseActionExecutor.sha256(firstBody),
                GitHubReleaseActionExecutor.sha256(landed))));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(result.externalReference()).isEqualTo(URL);
        verify(gitHub, never()).updateReleaseBody(anyString(), anyString(), anyLong(), anyString(), anyString());
    }

    @ParameterizedTest
    @EnumSource(GitHubReleaseResult.Status.class)
    void endsAnEditByWhereItGotTo(GitHubReleaseResult.Status status) {
        reads(firstBody, false);
        edits(status);

        ActionResult result = executor.execute(command(correctionOfFirst(null, null)));

        switch (status) {
            case FOUND -> assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
            case ABSENT -> assertThat(result.errorCode()).isEqualTo(GitHubReleaseActionExecutor.RELEASE_MISSING);
            case REJECTED, EXISTS -> assertThat(result.errorCode()).isEqualTo(GitHubReleaseActionExecutor.REJECTED);
            case UNREACHABLE -> assertThat(result.errorCode()).isEqualTo(ActionResult.DESTINATION_UNREACHABLE);
            case UNAVAILABLE, INVALID_RESPONSE -> {
                assertThat(result.outcome()).isEqualTo(ExecutionStatus.UNKNOWN);
                assertThat(result.errorCode()).isEqualTo(ActionResult.OUTCOME_UNKNOWN);
            }
        }
        if (status != GitHubReleaseResult.Status.FOUND && status != GitHubReleaseResult.Status.UNAVAILABLE
                && status != GitHubReleaseResult.Status.INVALID_RESPONSE) {
            assertThat(result.outcome()).isEqualTo(ExecutionStatus.FAILED);
        }
        // Only an edit that never left sent nothing.
        assertThat(result.sentBodySha256() == null).isEqualTo(status == GitHubReleaseResult.Status.UNREACHABLE);
    }

    @Test
    void saysWhatAFirstDeliverySentWithItsOwnMarker() {
        when(gitHub.releaseByTag("acme", "releaseflow", TAG, TOKEN))
                .thenReturn(new GitHubReleaseResult(GitHubReleaseResult.Status.ABSENT, null));
        String body = GitHubReleaseActionExecutor.firstBody(NOTE, actionRun);
        when(gitHub.createRelease("acme", "releaseflow", TAG, body, TOKEN)).thenReturn(new GitHubReleaseResult(
                GitHubReleaseResult.Status.FOUND, new GitHubRelease(RELEASE_ID, URL, body, false)));

        ActionResult result = executor.execute(command(null));

        assertThat(result.outcome()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(body).endsWith("\n\n<!-- releaseflow-action:" + actionRun + " -->");
        assertThat(result.sentBodySha256()).isEqualTo(GitHubReleaseActionExecutor.sha256(body)).matches("[0-9a-f]{64}");
    }

    @Test
    void escapesALineSoItReadsAsWrittenOnOneLine() {
        assertThat(GitHubReleaseActionExecutor.escapeLine("Keep <!-- this --> & `code`,\n# not *a* [link]_~"))
                .isEqualTo("Keep \\<!-- this --\\> \\& \\`code\\`, # not \\*a\\* \\[link\\]\\_\\~");
        assertThat(GitHubReleaseActionExecutor.escapeLine("A back\\slash\r\n\r\nand more"))
                .isEqualTo("A back\\\\slash and more");
    }

    @Test
    void hashesABodyWithNewLinesOnlyInLowercaseHexadecimal() {
        // printf 'a\nb' | sha256sum
        assertThat(GitHubReleaseActionExecutor.sha256("a\r\nb"))
                .isEqualTo(GitHubReleaseActionExecutor.sha256("a\nb"))
                .isEqualTo("7e18f737311b2dc3b2f269dd78396b0351f14fb66efa879f768cb23181883c78");
    }

    private ActionCommand.Correction correctionOfFirst(String correctedSha256, String sentSha256) {
        return new ActionCommand.Correction(first, "End users", 2, "Say <b>every</b>.", CORRECTED_AT, first,
                FIRST_NOTE, correctedSha256, sentSha256, URL);
    }

    private ActionCommand command(ActionCommand.Correction correction) {
        return new ActionCommand(actionRun, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), TAG, "End users",
                "en", NOTE, Map.of(GitHubReleaseActionExecutor.REPOSITORY, "acme/releaseflow"), null, correction);
    }

    private void reads(String body, boolean draft) {
        when(gitHub.releaseByTag("acme", "releaseflow", TAG, TOKEN)).thenReturn(new GitHubReleaseResult(
                GitHubReleaseResult.Status.FOUND, new GitHubRelease(RELEASE_ID, URL, body, draft)));
    }

    private void edits(GitHubReleaseResult.Status status) {
        when(gitHub.updateReleaseBody(eq("acme"), eq("releaseflow"), eq(RELEASE_ID), anyString(), eq(TOKEN)))
                .thenAnswer(call -> new GitHubReleaseResult(status, status == GitHubReleaseResult.Status.FOUND
                        ? new GitHubRelease(RELEASE_ID, URL, call.getArgument(3), false)
                        : null));
    }
}
