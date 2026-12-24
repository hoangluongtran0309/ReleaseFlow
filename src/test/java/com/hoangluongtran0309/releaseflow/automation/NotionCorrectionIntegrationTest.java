package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.support.NotionStub;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A correction of a Notion page, against the stand-in that keeps pages (ADR-0046, amended
 * 2026-12-13, parts 1, 2, and 6): the page the first delivery created gets its content replaced,
 * only while the integration is still its last editor. A delivery whose link names no page is
 * not offered, and the run checks again before any call.
 */
class NotionCorrectionIntegrationTest extends AutomationIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REASON = "The inbox lists every new change.";
    private static final String REVISION_2 = "# Release 1.4.0\n\nThe inbox lists every new change.\n";
    private static final String REVISION_3 = "# Release 1.4.0\n\nThe inbox lists each new change.\n";

    @Test
    void replacesTheContentOfThePageTheFirstDeliveryCreated() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);

        // A correction replaces the page people read, so it is picked.
        offer(delivered)
                .andExpect(jsonPath("$.items[0].actionType").value("NOTION"))
                .andExpect(jsonPath("$.items[0].unavailable").doesNotExist())
                .andExpect(jsonPath("$.items[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.items[0].picked").value(true));
        UUID runId = start(delivered, REASON);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].kind").value("CORRECTION"))
                .andExpect(jsonPath("$.actions[0].externalReference").value(NotionStub.PAGE_URL));
        NotionStub.Page page = NOTION.page(NotionStub.PAGE_ID);
        assertThat(page.markdown()).startsWith("Corrected on ").contains(REASON)
                // The page's title names the release, so the heading is left out.
                .endsWith("\n\nThe inbox lists every new change.\n").doesNotContain("# Release");
        assertThat(page.lastEditedBy()).isEqualTo(NotionStub.INTEGRATION);
        assertThat(NOTION.requests()).extracting(NotionStub.RecordedRequest::method)
                .containsExactly("POST", "GET", "PATCH");

        // A later correction replaces what the one before it wrote.
        correctByHand(delivered, REVISION_3, "Each, not every.");
        UUID second = start(delivered, "Each, not every.");
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", second).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).contains("each new change");
        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("NOTHING_NEWER"));
    }

    @Test
    void refusesAPageSomebodyEditedOrTookAwayAndRetriesFromTheRead() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        UUID runId = start(delivered, REASON);

        // Somebody edited the page in Notion.
        NOTION.editByHand(NotionStub.PAGE_ID, "Fixed a typo.");
        deliverEverything();
        expectFailed(runId, "notion_page_edited");
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).isEqualTo("Fixed a typo.");
        mockMvc.perform(get("/automation").session(delivered.owner().session()))
                .andExpect(content().string(containsString("The Notion page is gone, in the trash, no longer shared "
                        + "with the integration, or somebody else edited it last, so nothing was changed; correct it "
                        + "in Notion by hand.")));
        mockMvc.perform(get("/automation").param("lang", "vi").session(delivered.owner().session()))
                .andExpect(content().string(containsString("Trang Notion không còn, nằm trong thùng rác")));

        // In the trash, then gone.
        created();
        NOTION.trash(NotionStub.PAGE_ID);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "notion_page_edited");
        NOTION.deletePage(NotionStub.PAGE_ID);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "notion_page_edited");

        // A read that fails writes nothing.
        created();
        NOTION.failReads(503);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "correction_read_failed");
        NOTION.failReads(403);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "notion_rejected");

        // Notion refuses the replacement.
        NOTION.failReads(200);
        NOTION.failUpdates(400, false);
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(runId, "notion_rejected");

        // Back as the first delivery left it: the retry reads again and writes.
        NOTION.allowUpdates();
        retry(delivered, runId, "{}").andExpect(status().isOk());
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).contains(REASON);
    }

    @Test
    void settlesAnUnknownReplacementOnlyWhenConfirmedByWritingTheSameContentAgain() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        UUID runId = start(delivered, REASON);
        // The content was replaced, and then nobody heard how it ended.
        NOTION.failUpdates(503, true);
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("UNKNOWN"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("execution_outcome_unknown"));
        offer(delivered).andExpect(jsonPath("$.items[0].unavailable").value("UNKNOWN"));
        retry(delivered, runId, "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_unknown_needs_confirmation"));
        String landed = NOTION.page(NotionStub.PAGE_ID).markdown();

        // Notion cannot tell which call wrote the page, so the confirmed retry writes again: the
        // integration is still the last editor, and the content it writes is the same.
        NOTION.allowUpdates();
        retry(delivered, runId, "{\"confirmUnknown\":true}").andExpect(status().isOk());
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].attempts").value(2));
        assertThat(patches()).isEqualTo(2);
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).isEqualTo(landed);

        // A person who edited the page after the unknown write is never written over.
        correctByHand(delivered, REVISION_3, "Each, not every.");
        UUID second = start(delivered, "Each, not every.");
        NOTION.failUpdates(503, false);
        deliverEverything();
        NOTION.editByHand(NotionStub.PAGE_ID, "Fixed a typo.");
        NOTION.allowUpdates();
        retry(delivered, second, "{\"confirmUnknown\":true}").andExpect(status().isOk());
        deliverEverything();
        expectFailed(second, "notion_page_edited");
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).isEqualTo("Fixed a typo.");
    }

    @Test
    void neverOffersADeliveryThatRecordedNoLinkToAPageAndFailsOneThatLostItWithoutACall() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        for (String link : new String[]{null, "https://app.notion.com/p/Release-1-4-0"}) {
            recordLink(delivered, link);
            offer(delivered)
                    .andExpect(jsonPath("$.items[0].unavailable").value("TARGET_UNKNOWN"))
                    .andExpect(jsonPath("$.items[0].kind").doesNotExist())
                    .andExpect(jsonPath("$.items[0].picked").value(false));
            startRequest(delivered, REASON)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("automation_correction_not_offered"))
                    .andExpect(jsonPath("$.detail").value("Action 1 is not offered: its last delivery recorded no "
                            + "link to a page, so nothing says which page to correct."));
        }
        String form = "/automation/" + delivered.ruleId() + "/corrections";
        mockMvc.perform(get(form).session(delivered.owner().session())
                        .param("releaseId", delivered.releaseId().toString()))
                .andExpect(content().string(containsString(
                        "Its last delivery recorded no link to a page, so nothing says which page to correct.")));
        mockMvc.perform(get(form).session(delivered.owner().session()).param("lang", "vi")
                        .param("releaseId", delivered.releaseId().toString()))
                .andExpect(content().string(containsString("Lần gửi gần nhất của nó không ghi lại liên kết tới trang nào")));

        // The run reads the link again: one changed since the run was created means no call.
        recordLink(delivered, NotionStub.PAGE_URL);
        UUID runId = start(delivered, REASON);
        recordLink(delivered, "https://app.notion.com/p/Release-1-4-0");
        int calls = NOTION.requests().size();
        deliverEverything();
        expectFailed(runId, "correction_target_unknown");
        assertThat(NOTION.requests()).hasSize(calls);
    }

    @Test
    void correctsAPageWhoseLinkNotionGaveBeforeItMovedItsLinks() throws Exception {
        Delivered delivered = delivered();
        correctByHand(delivered, REVISION_2, REASON);
        String before = "https://www.notion.so/Release-1-4-0-" + NotionStub.PAGE_ID;
        recordLink(delivered, before);

        offer(delivered).andExpect(jsonPath("$.items[0].kind").value("CORRECTION"));
        UUID runId = start(delivered, REASON);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].externalReference").value(before));
        assertThat(NOTION.page(NotionStub.PAGE_ID).markdown()).contains(REASON);
    }

    /** A rule that files end users' English note as a Notion page, delivered. */
    private Delivered delivered() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, notionRule("Notes", "RELEASE_PUBLISHED", projectId, endUser))
                .andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = publishedRelease(owner, projectId, "1.4.0");
        deliverEverything();
        UUID ruleAction = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_rule_actions WHERE rule_id = ?", UUID.class, ruleId);
        UUID firstDelivery = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_action_runs WHERE rule_action_id = ? AND status = 'SUCCEEDED'",
                UUID.class, ruleAction);
        assertThat(jdbcTemplate.queryForObject("SELECT external_reference FROM automation_action_runs WHERE id = ?",
                String.class, firstDelivery)).isEqualTo(NotionStub.PAGE_URL);
        assertThat(NOTION.page(NotionStub.PAGE_ID).createdBy()).isEqualTo(NotionStub.INTEGRATION);
        return new Delivered(owner, projectId, releaseId, ruleId, ruleAction, firstDelivery);
    }

    private record Delivered(Owner owner, UUID projectId, UUID releaseId, UUID ruleId, UUID ruleAction,
                             UUID firstDelivery) {
    }

    // The page as the first delivery's create left it.
    private void created() {
        NOTION.putPage(NotionStub.PAGE_ID,
                new NotionStub.Page(NotionStub.INTEGRATION, NotionStub.INTEGRATION, false, false, REVISION_2));
    }

    private void recordLink(Delivered delivered, String link) {
        jdbcTemplate.update("UPDATE automation_action_runs SET external_reference = ? WHERE id = ?", link,
                delivered.firstDelivery());
    }

    private long patches() {
        return NOTION.requests().stream().filter(request -> request.method().equals("PATCH")).count();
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
}
