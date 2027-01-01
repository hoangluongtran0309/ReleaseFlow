package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.support.NotionStub;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The worker's own step that removes the links Notion added (ADR-0024, amended 2026-12-31): after
 * every delivery, beside the outcome that was recorded, and never at the same time as a correction
 * of the page.
 */
class NotionLinkCleanupIntegrationTest extends AutomationIntegrationTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String NAMES = "Set it in cli.properties, see README.md.\n";

    @Autowired
    private AutomationWorker worker;

    @Autowired
    private AutomationActionRunRepository actionRunRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void removesTheLinksAfterTheCorrectionIsRecordedAndSaysSo() throws Exception {
        Delivered delivered = delivered();
        // The note names nothing Notion links, so there is no step and no extra call.
        assertThat(cleanup(delivered.firstDelivery())).containsEntry("link_cleanup_status", null);
        assertThat(NOTION.requests()).hasSize(1);

        UUID runId = correct(delivered, NAMES, "Name localhost.");
        assertThat(worker.processOne()).isTrue();

        // Delivered, recorded, and only then cleaned up.
        UUID correction = actionRun(runId);
        assertThat(cleanup(correction)).containsEntry("status", "SUCCEEDED").containsEntry("link_cleanup_status", "PENDING");
        assertThat(NOTION.blocks(NotionStub.PAGE_ID).links()).hasSize(3);
        page(delivered, "en").andExpect(content().string(containsString(
                "Links Notion may have added to the page are waiting to be removed.")));

        assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        assertThat(NOTION.blocks(NotionStub.PAGE_ID).links()).isEmpty();
        run(delivered, runId)
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].errorCode").doesNotExist())
                .andExpect(jsonPath("$.actions[0].linkCleanup.status").value("CLEAN"))
                .andExpect(jsonPath("$.actions[0].linkCleanup.removed").value(3))
                .andExpect(jsonPath("$.actions[0].linkCleanup.remaining").doesNotExist())
                .andExpect(jsonPath("$.actions[0].linkCleanup.reason").doesNotExist())
                .andExpect(jsonPath("$.actions[0].linkCleanup.completedAt").exists());
        page(delivered, "en").andExpect(content().string(containsString("Removed 3 links Notion had added.")));
        page(delivered, "vi").andExpect(content().string(containsString("Đã gỡ 3 liên kết do Notion tự thêm.")));

        // The integration is still the page's last editor, so the next correction is accepted.
        UUID next = correct(delivered, "Set it in README.md.\n", "Again.");
        deliverEverything();
        run(delivered, next)
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].linkCleanup.removed").value(1));
    }

    @Test
    void leavesTheDeliverySucceededAndExplainsTheLinksThatStay() throws Exception {
        Delivered delivered = delivered();
        UUID runId = correct(delivered, NAMES, "Reason.");
        NOTION.failBlockUpdates(403, 1, null);
        deliverEverything();

        run(delivered, runId)
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].linkCleanup.status").value("LINKS_REMAIN"))
                .andExpect(jsonPath("$.actions[0].linkCleanup.removed").value(0))
                .andExpect(jsonPath("$.actions[0].linkCleanup.remaining").value(2))
                .andExpect(jsonPath("$.actions[0].linkCleanup.reason").value("notion_links_update_denied"));
        page(delivered, "en")
                .andExpect(content().string(containsString("2 links Notion added are still on the page.")))
                .andExpect(content().string(containsString("Update content capability")))
                .andExpect(content().string(containsString("you become the page&#39;s last editor")))
                .andExpect(content().string(not(containsString("Removed 0"))));
        page(delivered, "vi")
                .andExpect(content().string(containsString("Trang vẫn còn 2 liên kết do Notion tự thêm.")))
                .andExpect(content().string(containsString("bạn thành người sửa trang gần nhất")));
        // Nothing to retry: the delivery did not fail.
        mockMvc.perform(post("/api/automation/runs/{id}/retry", runId).session(delivered.owner().session())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
    }

    @Test
    void deliversEverythingElseBeforeItRemovesALink() throws Exception {
        Delivered delivered = delivered();
        UUID first = actionRun(correct(delivered, NAMES, "Reason."));
        assertThat(worker.processOne()).isTrue();
        assertThat(cleanup(first)).containsEntry("link_cleanup_status", "PENDING");

        // Published after the page was written: its delivery still goes first.
        publishedRelease(delivered.owner(), delivered.projectId(), "1.5.0");
        while (pendingDeliveriesOrPublications() > 0) {
            assertThat(worker.processOne()).isTrue();
            assertThat(cleanup(first)).containsEntry("link_cleanup_status", "PENDING");
        }
        assertThat(worker.processOne()).isTrue();
        assertThat(cleanup(first).get("link_cleanup_status")).isNotEqualTo("PENDING");
    }

    @Test
    void aCorrectionDoesNotWaitForAStepThatHasNotStartedAndDropsIt() throws Exception {
        Delivered delivered = delivered();
        UUID first = actionRun(correct(delivered, NAMES, "First."));
        assertThat(worker.processOne()).isTrue();
        UUID second = actionRun(correct(delivered, NAMES + "\nAnd localhost.\n", "Second."));

        // A correction that fails wrote nothing, so the step still has its page.
        NOTION.failUpdates(400, false);
        assertThat(worker.processOne()).isTrue();
        assertThat(cleanup(second)).containsEntry("status", "FAILED").containsEntry("link_cleanup_status", null);
        assertThat(cleanup(first)).containsEntry("link_cleanup_status", "PENDING");

        NOTION.allowUpdates();
        retry(delivered, second);
        assertThat(worker.processOne()).isTrue();
        assertThat(cleanup(second)).containsEntry("status", "SUCCEEDED").containsEntry("link_cleanup_status", "PENDING");
        assertThat(cleanup(first)).containsEntry("link_cleanup_status", "SUPERSEDED").containsEntry("status", "SUCCEEDED");
        page(delivered, "en").andExpect(content().string(containsString(
                "A later correction wrote this page again before the links Notion added were removed.")));

        deliverEverything();
        assertThat(cleanup(second)).containsEntry("link_cleanup_status", "CLEAN").containsEntry("link_cleanup_removed", 3);
        assertThat(NOTION.blocks(NotionStub.PAGE_ID).links()).isEmpty();
    }

    @Test
    void aCorrectionWaitsForAStepUnderWayAndForNoLongerThanFiveMinutes() throws Exception {
        Delivered delivered = delivered();
        UUID first = actionRun(correct(delivered, NAMES, "First."));
        assertThat(worker.processOne()).isTrue();
        // A worker claimed the step and stopped.
        claimedAgo(first, 4);
        UUID second = actionRun(correct(delivered, "Nothing to link.\n", "Second."));

        assertThat(worker.processOne()).isFalse();
        assertThat(cleanup(second)).containsEntry("status", "PENDING");

        claimedAgo(first, 6);
        assertThat(worker.processOne()).isTrue();
        assertThat(cleanup(second)).containsEntry("status", "SUCCEEDED").containsEntry("link_cleanup_status", null);
        assertThat(cleanup(first)).containsEntry("status", "SUCCEEDED")
                .containsEntry("link_cleanup_status", "LINKS_REMAIN")
                .containsEntry("link_cleanup_reason", "notion_links_step_stopped")
                .containsEntry("link_cleanup_removed", null)
                .containsEntry("link_cleanup_remaining", null);
        page(delivered, "en")
                .andExpect(content().string(containsString("Links Notion added may still be on the page.")))
                .andExpect(content().string(containsString("ReleaseFlow stopped before it finished.")));
    }

    @Test
    void neverStartsAStepWhileACorrectionIsWritingThePage() throws Exception {
        Delivered delivered = delivered();
        UUID first = actionRun(correct(delivered, NAMES, "First."));
        assertThat(worker.processOne()).isTrue();
        UUID second = actionRun(correct(delivered, NAMES, "Second.", 3));
        jdbcTemplate.update("UPDATE automation_action_runs SET status = 'RUNNING', claimed_at = now(), "
                + "started_at = now(), attempts = 1 WHERE id = ?", second);

        assertThat(worker.processOne()).isFalse();
        assertThat(cleanup(first)).containsEntry("link_cleanup_status", "PENDING");
    }

    @Test
    void twoWorkersThatClaimAtOnceNeverBothGetThePage() throws Exception {
        Delivered delivered = delivered();
        UUID first = actionRun(correct(delivered, NAMES, "First."));
        assertThat(worker.processOne()).isTrue();
        UUID second = actionRun(correct(delivered, NAMES, "Second.", 3));

        // Another worker has claimed the step and not committed when this one looks for a delivery.
        CompletableFuture<Boolean> processed = new TransactionTemplate(transactionManager).execute(status -> {
            assertThat(actionRunRepository.lockNextLinkCleanup()).get()
                    .extracting(AutomationActionRun::getId).isEqualTo(first);
            jdbcTemplate.update("UPDATE automation_action_runs SET link_cleanup_status = 'RUNNING', "
                    + "link_cleanup_claimed_at = now() WHERE id = ?", first);
            CompletableFuture<Boolean> other = CompletableFuture.supplyAsync(worker::processOne);
            waitUntilOneWaitsForTheLock();
            return other;
        });

        // It waited for the page's lock, saw the step, and left the correction for the next tick.
        assertThat(processed.get(10, TimeUnit.SECONDS)).isFalse();
        assertThat(cleanup(second)).containsEntry("status", "PENDING");
        assertThat(cleanup(first)).containsEntry("link_cleanup_status", "RUNNING");
    }

    private void waitUntilOneWaitsForTheLock() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            // PostgreSQL otherwise answers this transaction with what it saw the first time.
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            Integer waiting = jdbcTemplate.queryForObject("SELECT count(*) FROM pg_stat_activity "
                    + "WHERE wait_event_type = 'Lock' AND query LIKE '%automation_action_runs%'", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("The other worker never waited for the page's lock.");
    }

    private int pendingDeliveriesOrPublications() {
        return jdbcTemplate.queryForObject("""
                SELECT (SELECT count(*) FROM automation_action_runs WHERE status = 'PENDING')
                     + (SELECT count(*) FROM automation_publish_jobs WHERE status = 'PENDING')
                """, Integer.class);
    }

    private void claimedAgo(UUID actionRun, int minutes) {
        jdbcTemplate.update("UPDATE automation_action_runs SET link_cleanup_status = 'RUNNING', "
                + "link_cleanup_claimed_at = now() - make_interval(mins => ?) WHERE id = ?", minutes, actionRun);
    }

    private Map<String, Object> cleanup(UUID actionRun) {
        return jdbcTemplate.queryForMap("SELECT status, link_cleanup_status, link_cleanup_removed, "
                + "link_cleanup_remaining, link_cleanup_reason FROM automation_action_runs WHERE id = ?", actionRun);
    }

    private UUID actionRun(UUID runId) {
        return jdbcTemplate.queryForObject("SELECT id FROM automation_action_runs WHERE run_id = ?", UUID.class, runId);
    }

    private ResultActions run(Delivered delivered, UUID runId) throws Exception {
        return mockMvc.perform(get("/api/automation/runs/{id}", runId).session(delivered.owner().session()))
                .andExpect(status().isOk());
    }

    private ResultActions page(Delivered delivered, String language) throws Exception {
        return mockMvc.perform(get("/automation").param("lang", language).session(delivered.owner().session()))
                .andExpect(status().isOk());
    }

    private void retry(Delivered delivered, UUID actionRun) throws Exception {
        UUID runId = jdbcTemplate.queryForObject("SELECT run_id FROM automation_action_runs WHERE id = ?", UUID.class,
                actionRun);
        mockMvc.perform(post("/api/automation/runs/{id}/retry", runId).session(delivered.owner().session())
                .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
    }

    /** A rule that files end users' English note as a Notion page, delivered. */
    private Delivered delivered() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID ruleId = createdRuleId(createRule(owner, notionRule("Notes", "RELEASE_PUBLISHED", projectId,
                audienceId(owner, "end_user"))).andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = publishedRelease(owner, projectId, "1.4.0");
        deliverEverything();
        UUID ruleAction = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_rule_actions WHERE rule_id = ?", UUID.class, ruleId);
        UUID firstDelivery = jdbcTemplate.queryForObject(
                "SELECT id FROM automation_action_runs WHERE rule_action_id = ?", UUID.class, ruleAction);
        return new Delivered(owner, projectId, releaseId, ruleId, ruleAction, firstDelivery);
    }

    private record Delivered(Owner owner, UUID projectId, UUID releaseId, UUID ruleId, UUID ruleAction,
                             UUID firstDelivery) {
    }

    // The same words are no new revision, so a repeat says which one it is.
    private UUID correct(Delivered delivered, String content, String reason, int nth) throws Exception {
        return correct(delivered, content + "\nRevision " + nth + ".\n", reason);
    }

    private UUID correct(Delivered delivered, String content, String reason) throws Exception {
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
        String body = mockMvc.perform(post("/api/automation/rules/{id}/corrections", delivered.ruleId())
                        .session(delivered.owner().session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("releaseId", delivered.releaseId(), "reason", reason,
                                "requestId", UUID.randomUUID(), "ruleActionIds", List.of(delivered.ruleAction())))))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }
}
