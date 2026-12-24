package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.changelog.CorrectionLine;
import com.hoangluongtran0309.releaseflow.support.GitHubStub;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A correction of a GitHub Release, against the stub standing in for GitHub (ADR-0046, amended
 * 2026-12-13, parts 1, 2, and 9): the release of the version's tag is edited in place, only over
 * the body the corrected delivery sent, and every body sent is recorded by its SHA-256 (V46).
 */
class GitHubReleaseCorrectionIntegrationTest extends AutomationIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TAG = "1.4.0";
    private static final String REASON = "Say <b>every</b> & keep `case`.";
    private static final String REVISION_2 = "# Release 1.4.0\n\nThe inbox lists every new change.\n";
    private static final String REVISION_3 = "# Release 1.4.0\n\nThe inbox lists each new change.\n";

    @Test
    void editsTheReleaseInPlaceWithTheLineTheNoteAndTheFirstDeliverysMarker() throws Exception {
        Delivered delivered = delivered();
        String firstBody = GITHUB.releaseBody(TAG);
        // A first delivery records what it sent, too.
        assertThat(sentBody(delivered.firstDelivery())).isEqualTo(GitHubReleaseActionExecutor.sha256(firstBody));
        correctByHand(delivered, REVISION_2, REASON);

        // A correction replaces the text people read, so it is picked.
        offer(delivered)
                .andExpect(jsonPath("$.items[0].actionType").value("GITHUB_RELEASE"))
                .andExpect(jsonPath("$.items[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.items[0].picked").value(true))
                .andExpect(jsonPath("$.items[0].carriedRevision").value(1))
                .andExpect(jsonPath("$.items[0].latestRevision").value(2));
        GITHUB.reset();
        GITHUB.publishedRelease(TAG, firstBody);
        UUID runId = start(delivered, REASON);
        deliverEverything();

        UUID correction = actionRun(runId);
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.actions[0].correctsRevision").value(1))
                .andExpect(jsonPath("$.actions[0].externalReference")
                        .value("https://github.com/acme/releaseflow/releases/tag/1.4.0"));
        // "Corrected on 19 December 2026: ", the day the run was created, holds nothing to escape.
        String line = CorrectionLine.of("en", createdAt(runId), REASON);
        String expected = line.substring(0, line.indexOf(": ") + 2)
                + "Say \\<b\\>every\\</b\\> \\& keep \\`case\\`.\n\n" + REVISION_2 + "\n\n"
                + "<!-- releaseflow-action:" + delivered.firstDelivery() + " -->";
        assertThat(GITHUB.releaseBody(TAG)).isEqualTo(expected);
        assertThat(sentBody(correction)).isEqualTo(GitHubReleaseActionExecutor.sha256(expected));
        // One read of the tag and one edit of that release's body: nothing is created.
        assertThat(GITHUB.releaseRequests()).extracting(GitHubStub.RecordedRequest::method)
                .containsExactly("GET", "PATCH");

        // A later correction compares the release with what the correction before it sent, and
        // keeps the first delivery's marker.
        correctByHand(delivered, REVISION_3, "Each, not every.");
        UUID second = start(delivered, "Each, not every.");
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].correctsRevision").value(2));
        assertThat(GITHUB.releaseBody(TAG)).contains(REVISION_3)
                .endsWith("\n\n<!-- releaseflow-action:" + delivered.firstDelivery() + " -->")
                .doesNotContain(correction.toString());
        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("NOTHING_NEWER"));
    }

    @Test
    void rebuildsTheBodyOfAFirstDeliveryFromBeforeV46ReadingCarriageReturnsAsNewLines() throws Exception {
        Delivered delivered = delivered();
        // A delivery from before V46 recorded nothing; its body is the note and its marker.
        jdbcTemplate.update("UPDATE automation_action_runs SET sent_body_sha256 = NULL WHERE id = ?",
                delivered.firstDelivery());
        GITHUB.publishedRelease(TAG, GITHUB.releaseBody(TAG).replace("\n", "\r\n"));
        correctByHand(delivered, REVISION_2, REASON);

        UUID runId = start(delivered, REASON);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(GITHUB.releaseBody(TAG)).contains(REVISION_2);
    }

    @Test
    void retriesAFailedCorrectionFromTheReadAndWritesOnlyOverWhatWasDelivered() throws Exception {
        Delivered delivered = delivered();
        String firstBody = GITHUB.releaseBody(TAG);
        correctByHand(delivered, REVISION_2, REASON);
        UUID runId = start(delivered, REASON);

        // A person edited the release: nothing is written over it.
        String edited = firstBody + "\n\nEdited by hand.";
        GITHUB.publishedRelease(TAG, edited);
        deliverEverything();
        expectFailed(runId, "github_release_edited");
        assertThat(GITHUB.releaseBody(TAG)).isEqualTo(edited);
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString(
                        "Somebody edited the GitHub Release after ReleaseFlow wrote it, so nothing was changed; "
                                + "correct it on GitHub by hand.")));
        mockMvc.perform(get("/automation").param("lang", "vi").session(delivered.owner().session()))
                .andExpect(content().string(containsString(
                        "Có người đã sửa GitHub Release sau khi ReleaseFlow ghi nó, nên không có gì thay đổi")));

        // Without the first delivery's marker, it is somebody else's release.
        GITHUB.publishedRelease(TAG, "Written by somebody else.");
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "github_release_conflict");

        // The release is gone, or a draft.
        GITHUB.reset();
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "github_release_missing");
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString(
                        "The version&#39;s tag has no published GitHub Release, so nothing was changed.")));
        GITHUB.publishedRelease(TAG, firstBody);
        GITHUB.draftRelease(TAG);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "github_release_missing");

        // A read that fails writes nothing, so it is a failure too.
        GITHUB.reset();
        GITHUB.publishedRelease(TAG, firstBody);
        GITHUB.failReleaseLookup(503);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "github_unavailable");
        GITHUB.reset();
        GITHUB.publishedRelease(TAG, firstBody);
        GITHUB.failReleaseLookup(403);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "github_rejected");

        // GitHub refuses the edit: nothing was written.
        GITHUB.reset();
        GITHUB.publishedRelease(TAG, firstBody);
        GITHUB.failReleaseUpdate(422, false);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "github_rejected");
        assertThat(GITHUB.releaseBody(TAG)).isEqualTo(firstBody);

        // The release the corrected delivery left is back as it was: the retry writes.
        GITHUB.allowReleaseUpdates();
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(GITHUB.releaseBody(TAG)).contains(REVISION_2);
    }

    @Test
    void settlesAnUnknownEditOnlyWhenConfirmedAndNeverWritesTwice() throws Exception {
        Delivered delivered = delivered();
        String firstBody = GITHUB.releaseBody(TAG);
        correctByHand(delivered, REVISION_2, REASON);
        UUID runId = start(delivered, REASON);
        // The edit landed, and then nobody heard how it ended.
        GITHUB.failReleaseUpdate(500, true);
        deliverEverything();

        UUID correction = actionRun(runId);
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("execution_outcome_unknown"));
        String landed = GITHUB.releaseBody(TAG);
        assertThat(sentBody(correction)).isEqualTo(GitHubReleaseActionExecutor.sha256(landed));
        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("UNKNOWN"));
        retry(delivered, runId, "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_unknown_needs_confirmation"));

        GITHUB.allowReleaseUpdates();
        int sent = GITHUB.sentBodies().size();
        retry(delivered, runId, "{\"confirmUnknown\":true}").andExpect(status().isOk());
        deliverEverything();

        // The body it sent is there: its write landed, and nothing is sent again.
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].attempts").value(2));
        assertThat(GITHUB.sentBodies()).hasSize(sent);
        assertThat(GITHUB.releaseBody(TAG)).isEqualTo(landed);

        // An edit that did not land leaves the corrected delivery's body, which a confirmed retry writes over.
        correctByHand(delivered, REVISION_3, "Each, not every.");
        UUID second = start(delivered, "Each, not every.");
        GITHUB.failReleaseUpdate(502, false);
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("UNKNOWN"));
        assertThat(GITHUB.releaseBody(TAG)).isEqualTo(landed);
        GITHUB.allowReleaseUpdates();
        retry(delivered, second, "{\"confirmUnknown\":true}").andExpect(status().isOk());
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(GITHUB.releaseBody(TAG)).contains(REVISION_3)
                .endsWith("<!-- releaseflow-action:" + delivered.firstDelivery() + " -->");
        assertThat(firstBody).isNotEqualTo(landed);
    }

    @Test
    void recordsASentBodyOnlyOnAGitHubReleaseActionRunAndInLowercaseHexadecimal() throws Exception {
        Delivered delivered = delivered();
        UUID endUser = audienceId(delivered.owner(), "end_user");
        UUID changelog = createdRuleId(createRule(delivered.owner(), """
                {"name":"Changelog","triggerType":"MANUAL","projectId":"%s",
                 "actions":[{"actionType":"PUBLIC_CHANGELOG","audienceId":"%s","language":"en"}]}
                """.formatted(delivered.projectId(), endUser)).andExpect(status().isCreated()));
        enable(delivered.owner(), changelog).andExpect(status().isOk());
        UUID run = UUID.fromString(JsonPath.read(mockMvc.perform(post("/api/automation/rules/{id}/execute", changelog)
                        .session(delivered.owner().session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("releaseId", delivered.releaseId(),
                                "requestId", UUID.randomUUID()))))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(), "$.id"));
        deliverEverything();
        assertThat(sentBody(actionRun(run))).isNull();
        String hash = GitHubReleaseActionExecutor.sha256("anything");

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE automation_action_runs SET sent_body_sha256 = ? WHERE id = ?", hash, actionRun(run)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE automation_action_runs SET sent_body_sha256 = ? WHERE id = ?", hash.toUpperCase(),
                delivered.firstDelivery()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE automation_action_runs SET sent_body_sha256 = ? WHERE id = ?", hash.substring(1),
                delivered.firstDelivery()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** A rule that publishes end users' English note as the GitHub Release of 1.4.0, delivered. */
    private Delivered delivered() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        connectGitHubSource(owner, projectId, "releaseflow");
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, """
                {"name":"Publish","triggerType":"RELEASE_PUBLISHED","projectId":"%s","actions":[
                  {"actionType":"GITHUB_RELEASE","audienceId":"%s","language":"en"}]}
                """.formatted(projectId, endUser)).andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = publishedRelease(owner, projectId, TAG);
        deliverEverything();
        UUID ruleAction = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_rule_actions WHERE rule_id = ?", UUID.class, ruleId);
        UUID firstDelivery = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_action_runs WHERE rule_action_id = ? AND status = 'SUCCEEDED'",
                UUID.class, ruleAction);
        assertThat(GITHUB.releaseBody(TAG)).endsWith("<!-- releaseflow-action:" + firstDelivery + " -->");
        return new Delivered(owner, projectId, releaseId, ruleId, ruleAction, firstDelivery);
    }

    private record Delivered(Owner owner, UUID projectId, UUID releaseId, UUID ruleId, UUID ruleAction,
                             UUID firstDelivery) {
    }

    private void correctByHand(Delivered delivered, String content, String reason) throws Exception {
        UUID noteId = jdbcTemplate.queryForObject("""
                SELECT note.id FROM release_audience_notes note
                JOIN audience_definitions audience ON audience.id = note.audience_id
                WHERE note.release_id = ? AND audience.code = 'end_user' AND note.language = 'en'
                """, UUID.class, delivered.releaseId());
        int corrects = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(revision), 1) FROM release_note_revisions WHERE note_id = ?", Integer.class, noteId);
        mockMvc.perform(post("/api/projects/{p}/releases/{r}/notes/{n}/revisions", delivered.projectId(),
                        delivered.releaseId(), noteId)
                        .session(delivered.owner().session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("corrects", corrects, "content", content,
                                "reason", reason))))
                .andExpect(status().isCreated());
    }

    private ResultActions offer(Delivered delivered) throws Exception {
        return mockMvc.perform(get("/api/automation/rules/{id}/corrections", delivered.ruleId())
                        .session(delivered.owner().session()).param("releaseId", delivered.releaseId().toString()))
                .andExpect(status().isOk());
    }

    private UUID start(Delivered delivered, String reason) throws Exception {
        String body = mockMvc.perform(post("/api/automation/rules/{id}/corrections", delivered.ruleId())
                        .session(delivered.owner().session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("releaseId", delivered.releaseId(), "reason", reason,
                                "requestId", UUID.randomUUID(), "ruleActionIds", List.of(delivered.ruleAction())))))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private ResultActions retry(Delivered delivered, UUID runId, String body) throws Exception {
        return mockMvc.perform(post("/api/automation/runs/{id}/retry", runId).session(delivered.owner().session())
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void expectFailed(UUID runId, String errorCode) {
        assertThat(jdbcTemplate.queryForMap(
                "SELECT status, error_code FROM automation_action_runs WHERE run_id = ?", runId))
                .containsEntry("status", "FAILED")
                .containsEntry("error_code", errorCode);
    }

    private UUID actionRun(UUID runId) {
        return jdbcTemplate.queryForObject("SELECT id FROM automation_action_runs WHERE run_id = ?", UUID.class, runId);
    }

    private String sentBody(UUID actionRunId) {
        return jdbcTemplate.queryForObject(
                "SELECT sent_body_sha256 FROM automation_action_runs WHERE id = ?", String.class, actionRunId);
    }

    private java.time.Instant createdAt(UUID runId) {
        return jdbcTemplate.queryForObject("SELECT created_at FROM automation_runs WHERE id = ?", Timestamp.class, runId)
                .toInstant();
    }
}
