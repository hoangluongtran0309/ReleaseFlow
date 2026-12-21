package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.support.ConfluenceStub;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A correction of a Confluence page, against the stand-in that keeps versions (ADR-0046, amended
 * 2026-12-13, parts 1, 2, and 6): the page the first delivery recorded gets a new version, only
 * over the version ReleaseFlow last wrote. A delivery whose link names no page, or a page on another
 * site than the action's, is not offered, and the run checks again before any call.
 */
class ConfluenceCorrectionIntegrationTest extends AutomationIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LINK = ConfluenceStub.SITE + "/wiki/spaces/42/pages/" + ConfluenceStub.PAGE_ID;
    private static final String REASON = "The inbox lists every new change.";
    private static final String REVISION_2 = "# Release 1.4.0\n\nThe inbox lists every new change.\n";
    private static final String REVISION_3 = "# Release 1.4.0\n\nThe inbox lists each new change.\n";

    @Test
    void writesANewVersionOfTheSamePageWithTheReasonAndItsMarkerAsTheMessage() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);

        // A correction replaces the page people read, so it is picked.
        offer(delivered)
                .andExpect(jsonPath("$.items[0].actionType").value("CONFLUENCE"))
                .andExpect(jsonPath("$.items[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.items[0].picked").value(true));
        UUID runId = start(delivered, REASON);
        deliverEverything();

        UUID correction = actionRun(runId);
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.actions[0].externalReference").value(LINK));
        ConfluenceStub.Page page = CONFLUENCE.page(ConfluenceStub.PAGE_ID);
        assertThat(page.version()).isEqualTo(2);
        assertThat(page.title()).isEqualTo("Release 1.4.0");
        assertThat(page.message()).isEqualTo(REASON + " releaseflow-action:" + correction);
        assertThat(page.storage()).startsWith("<p>Corrected on ").contains("every new change");
        assertThat(CONFLUENCE.requests()).extracting(ConfluenceStub.RecordedRequest::method)
                .containsExactly("POST", "GET", "PUT");

        // A later correction writes over the version the one before it wrote.
        correctByHand(delivered, REVISION_3, "Each, not every.");
        UUID second = start(delivered, "Each, not every.");
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(3);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).storage()).contains("each new change");
        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("NOTHING_NEWER"));
    }

    @Test
    void refusesAPageSomebodyEditedOrTookAwayAndRetriesFromTheRead() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        UUID runId = start(delivered, REASON);

        // Somebody saved a version of their own.
        CONFLUENCE.saveVersionByHand(ConfluenceStub.PAGE_ID, "Fixed a typo.");
        deliverEverything();
        expectFailed(runId, "confluence_page_edited");
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString("The Confluence page is gone, or somebody saved a version "
                        + "after ReleaseFlow wrote it, so nothing was changed; correct it in Confluence by hand.")));
        mockMvc.perform(get("/automation").param("lang", "vi").session(delivered.owner().session()))
                .andExpect(content().string(containsString("Trang Confluence không còn, hoặc có người đã lưu")));

        // The page is gone.
        CONFLUENCE.deletePage(ConfluenceStub.PAGE_ID);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "confluence_page_edited");

        // A read that fails writes nothing.
        firstVersion();
        CONFLUENCE.failReads(503);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "correction_read_failed");
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString(
                        "The page could not be read, so nothing was changed; running it again reads it again.")));
        CONFLUENCE.reset();
        firstVersion();
        CONFLUENCE.failReads(403);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "confluence_rejected");

        // Somebody saves a version between the read and the write: Confluence answers 409.
        CONFLUENCE.reset();
        firstVersion();
        CONFLUENCE.failUpdates(409, false);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "confluence_page_edited");

        // Back as the first delivery left it: the retry writes.
        CONFLUENCE.allowUpdates();
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);
    }

    @Test
    void settlesAnUnknownVersionOnlyWhenConfirmedAndNeverWritesTwice() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        UUID runId = start(delivered, REASON);
        // The version was saved, and then nobody heard how it ended.
        CONFLUENCE.failUpdates(502, true);
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("execution_outcome_unknown"));
        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("UNKNOWN"));
        retry(delivered, runId, "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_unknown_needs_confirmation"));

        CONFLUENCE.allowUpdates();
        long writes = puts();
        retry(delivered, runId, "{\"confirmUnknown\":true}").andExpect(status().isOk());
        deliverEverything();

        // The current version names this action run: its write landed, and nothing is written again.
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].attempts").value(2));
        assertThat(puts()).isEqualTo(writes);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);

        // A version that was not saved leaves the corrected delivery's, which a confirmed retry writes over.
        correctByHand(delivered, REVISION_3, "Each, not every.");
        UUID second = start(delivered, "Each, not every.");
        CONFLUENCE.failUpdates(503, false);
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("UNKNOWN"));
        CONFLUENCE.allowUpdates();
        retry(delivered, second, "{\"confirmUnknown\":true}").andExpect(status().isOk());
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(3);
    }

    @Test
    void neverOffersADeliveryThatRecordedNoLinkToAPageAndFailsOneThatLostItWithoutACall() throws Exception {
        // Confluence answered 2xx without naming the page, so the delivery recorded no link.
        CONFLUENCE.createWithoutId();
        Delivered delivered = delivered();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT external_reference FROM automation_action_runs WHERE id = ?", String.class,
                delivered.firstDelivery())).isNull();
        correctByHand(delivered, REVISION_2, REASON);

        offer(delivered)
                .andExpect(jsonPath("$.items[0].unavailable").value("TARGET_UNKNOWN"))
                .andExpect(jsonPath("$.items[0].kind").doesNotExist())
                .andExpect(jsonPath("$.items[0].picked").value(false));
        startRequest(delivered, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_correction_not_offered"))
                .andExpect(jsonPath("$.detail").value("Action 1 is not offered: its last delivery recorded no link "
                        + "to a page, so nothing says which page to correct."));
        // The form says why, in either interface language.
        String form = "/automation/" + delivered.ruleId() + "/corrections";
        mockMvc.perform(get(form).session(delivered.owner().session())
                        .param("releaseId", delivered.releaseId().toString()))
                .andExpect(content().string(containsString(
                        "Its last delivery recorded no link to a page, so nothing says which page to correct.")));
        mockMvc.perform(get(form).session(delivered.owner().session()).param("lang", "vi")
                        .param("releaseId", delivered.releaseId().toString()))
                .andExpect(content().string(containsString(
                        "Lần gửi gần nhất của nó không ghi lại liên kết tới trang nào, nên không biết phải sửa trang nào.")));

        // The run checks again: a link lost after the run was created means no call.
        jdbcTemplate.update("UPDATE automation_action_runs SET external_reference = ? WHERE id = ?", LINK,
                delivered.firstDelivery());
        UUID runId = start(delivered, REASON);
        jdbcTemplate.update("UPDATE automation_action_runs SET external_reference = NULL WHERE id = ?",
                delivered.firstDelivery());
        int calls = CONFLUENCE.requests().size();
        deliverEverything();
        expectFailed(runId, "correction_target_unknown");
        assertThat(CONFLUENCE.requests()).hasSize(calls);
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString(
                        "Its last delivery recorded no link to a page, so nothing was called.")));
    }

    @Test
    void treatsALinkOnTheActionsSiteThatNamesNoPageAsNoLink() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        recordLink(delivered, ConfluenceStub.SITE + "/wiki/spaces/42/overview");

        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("TARGET_UNKNOWN"));
        startRequest(delivered, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_correction_not_offered"));

        // The same link found by the run, after the run was created: no call.
        recordLink(delivered, LINK);
        UUID runId = start(delivered, REASON);
        recordLink(delivered, ConfluenceStub.SITE + "/wiki/spaces/42/overview");
        int calls = CONFLUENCE.requests().size();
        deliverEverything();
        expectFailed(runId, "correction_target_unknown");
        assertThat(CONFLUENCE.requests()).hasSize(calls);
    }

    @Test
    void neverOffersAPageOnAnotherSiteAndFailsARunThatFindsOneWithoutACall() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        // An administrator points the action at another site after it delivered.
        editSite(delivered, "https://other.atlassian.net");

        offer(delivered)
                .andExpect(jsonPath("$.items[0].unavailable").value("OTHER_SITE"))
                .andExpect(jsonPath("$.items[0].kind").doesNotExist())
                .andExpect(jsonPath("$.items[0].picked").value(false));
        startRequest(delivered, REASON)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_correction_not_offered"))
                .andExpect(jsonPath("$.detail").value("Action 1 is not offered: its last delivery wrote a page on "
                        + "another Confluence site than this action's, so it cannot be corrected from here."));
        String form = "/automation/" + delivered.ruleId() + "/corrections";
        mockMvc.perform(get(form).session(delivered.owner().session())
                        .param("releaseId", delivered.releaseId().toString()))
                .andExpect(content().string(containsString("Its last delivery wrote a page on another Confluence "
                        + "site than this action&#39;s, so it cannot be corrected from here.")));
        mockMvc.perform(get(form).session(delivered.owner().session()).param("lang", "vi")
                        .param("releaseId", delivered.releaseId().toString()))
                .andExpect(content().string(containsString("Lần gửi gần nhất của nó ghi một trang trên site "
                        + "Confluence khác với site của action này, nên không sửa được từ đây.")));

        // Offered on its own site again. A run takes the action's configuration when it is
        // created, so an edit after that does not reach it; the run still reads the link again,
        // and one changed since to name a page on another site means no call.
        editSite(delivered, ConfluenceStub.SITE);
        UUID runId = start(delivered, REASON);
        recordLink(delivered, "https://other.atlassian.net/wiki/spaces/42/pages/" + ConfluenceStub.PAGE_ID);
        int calls = CONFLUENCE.requests().size();
        deliverEverything();
        expectFailed(runId, "correction_target_other_site");
        assertThat(CONFLUENCE.requests()).hasSize(calls);
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString("Its last delivery wrote a page on another Confluence "
                        + "site than this action&#39;s, so nothing was called.")));
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(1);
    }

    @Test
    void stillOffersAndCorrectsAPageOnItsSiteWrittenAgainInAnotherCase() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        editSite(delivered, "HTTPS://ACME.Atlassian.net/");

        offer(delivered)
                .andExpect(jsonPath("$.items[0].unavailable").doesNotExist())
                .andExpect(jsonPath("$.items[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.items[0].picked").value(true));
        UUID runId = start(delivered, REASON);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].externalReference").value(LINK));
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(2);
    }

    /** A rule that publishes end users' English note as a Confluence page, delivered. */
    private Delivered delivered() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, confluenceRule("Wiki", "RELEASE_PUBLISHED", projectId, endUser))
                .andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = publishedRelease(owner, projectId, "1.4.0");
        deliverEverything();
        UUID ruleAction = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_rule_actions WHERE rule_id = ?", UUID.class, ruleId);
        UUID firstDelivery = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_action_runs WHERE rule_action_id = ? AND status = 'SUCCEEDED'",
                UUID.class, ruleAction);
        assertThat(CONFLUENCE.page(ConfluenceStub.PAGE_ID).version()).isEqualTo(1);
        return new Delivered(owner, projectId, releaseId, ruleId, ruleAction, firstDelivery);
    }

    private record Delivered(Owner owner, UUID projectId, UUID releaseId, UUID ruleId, UUID ruleAction,
                             UUID firstDelivery) {
    }

    // The site of the delivered action, edited by its administrator; the action and its token stay.
    private void editSite(Delivered delivered, String siteUrl) throws Exception {
        UUID audience = jdbcTemplate.queryForObject(
                "SELECT audience_id FROM automation_rule_actions WHERE id = ?", UUID.class, delivered.ruleAction());
        String rule = """
                {"name":"Wiki","triggerType":"RELEASE_PUBLISHED","projectId":"%s",
                 "actions":[{"id":"%s","actionType":"CONFLUENCE","audienceId":"%s","language":"en",
                 "siteUrl":"%s","email":"%s","spaceId":"42"}]}
                """.formatted(delivered.projectId(), delivered.ruleAction(), audience, siteUrl, CONFLUENCE_ACCOUNT);
        mockMvc.perform(put("/api/automation/rules/{id}", delivered.ruleId()).session(delivered.owner().session())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content(rule))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT id FROM automation_rule_actions WHERE rule_id = ?",
                UUID.class, delivered.ruleId())).isEqualTo(delivered.ruleAction());
    }

    private void recordLink(Delivered delivered, String link) {
        jdbcTemplate.update("UPDATE automation_action_runs SET external_reference = ? WHERE id = ?", link,
                delivered.firstDelivery());
    }

    // Version 1 of the page, as the first delivery's create left it.
    private void firstVersion() {
        CONFLUENCE.putPage(ConfluenceStub.PAGE_ID,
                new ConfluenceStub.Page("current", "Release 1.4.0", 1, "", "<p>The inbox lists new changes.</p>"));
    }

    private long puts() {
        return CONFLUENCE.requests().stream().filter(request -> request.method().equals("PUT")).count();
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

    private ResultActions startRequest(Delivered delivered, String reason) throws Exception {
        return mockMvc.perform(post("/api/automation/rules/{id}/corrections", delivered.ruleId())
                .session(delivered.owner().session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("releaseId", delivered.releaseId(), "reason", reason,
                        "requestId", UUID.randomUUID(), "ruleActionIds", List.of(delivered.ruleAction())))));
    }

    private UUID start(Delivered delivered, String reason) throws Exception {
        String body = startRequest(delivered, reason).andExpect(status().isAccepted())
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
}
