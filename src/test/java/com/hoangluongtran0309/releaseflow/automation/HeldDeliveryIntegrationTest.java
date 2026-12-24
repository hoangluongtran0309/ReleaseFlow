package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.change.ChangeWorker;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Two workers on the application's own scheduler at once, as a deployment runs them: a
 * delivery that is held does not stop a change from being processed. The tests elsewhere
 * drive each worker by hand, so here the two are put on the scheduler for this test only.
 */
class HeldDeliveryIntegrationTest extends AutomationIntegrationTestBase {

    private static final Duration TICK = Duration.ofMillis(50);
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @Autowired
    private TaskScheduler taskScheduler;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private AutomationWorker worker;

    private final List<ScheduledFuture<?>> scheduled = new ArrayList<>();

    @AfterEach
    void stopTheWorkers() {
        scheduled.forEach(future -> future.cancel(false));
    }

    @Test
    void aHeldDeliveryDoesNotStopChangeProcessing() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, slackRule("Announce", "MANUAL", projectId, endUser, "en"))
                .andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = publishedRelease(owner, projectId, "1.4.0");
        Webhook webhook = connectWithWebhook(owner, projectId);
        GITHUB.respondWithFiles("src/main/java/Export.java");
        deliver(webhook, 7, "feat: add CSV export");
        // Slack answers only after the delivery's timeout, so the delivery holds its worker
        // until then, and ends unknown.
        SLACK.delay(Duration.ofSeconds(10));

        execute(owner, ruleId, releaseId);
        schedule(() -> worker.processOne());
        awaitUntil("the delivery to start", () -> "RUNNING".equals(action().get("status")));
        schedule(() -> ChangeWorker.processOne(context));
        awaitUntil("the change to be processed", () -> "COMPLETED".equals(job(7).get("status")));
        awaitUntil("the delivery to end", () -> "UNKNOWN".equals(action().get("status")));

        // The change was taken and finished while the delivery held its worker.
        Map<String, Object> action = action();
        Map<String, Object> job = job(7);
        assertThat(instant(job, "claimed_at")).isAfter(instant(action, "claimed_at"));
        assertThat(instant(job, "completed_at")).isBefore(instant(action, "completed_at"));
    }

    private void schedule(BooleanSupplier processOne) {
        scheduled.add(taskScheduler.scheduleWithFixedDelay(() -> {
            while (processOne.getAsBoolean()) {
                // Drain, as the worker's own schedule does.
            }
        }, TICK));
    }

    private void execute(Owner owner, UUID ruleId, UUID releaseId) throws Exception {
        mockMvc.perform(post("/api/automation/rules/{ruleId}/execute", ruleId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"releaseId\":\"%s\",\"requestId\":\"%s\"}".formatted(releaseId, UUID.randomUUID())))
                .andExpect(status().isAccepted());
    }

    private Webhook connectWithWebhook(Owner owner, UUID projectId) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/projects/{projectId}/sources", projectId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"owner\":\"acme\",\"repository\":\"releaseflow\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String body = created.getResponse().getContentAsString();
        mockMvc.perform(put("/api/projects/{projectId}/sources/{sourceId}/token", projectId, JsonPath.read(body, "$.id"))
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"%s\"}".formatted(GITHUB_TOKEN)))
                .andExpect(status().isNoContent());
        return new Webhook(JsonPath.read(body, "$.webhookPath"), JsonPath.read(body, "$.webhookSecret"));
    }

    private void deliver(Webhook webhook, int number, String title) throws Exception {
        String body = """
                {"action":"closed","number":%d,"pull_request":{"number":%d,"title":"%s","body":null,\
                "merged":true,"merged_at":"2026-09-10T09:14:22Z",\
                "merge_commit_sha":"0123456789abcdef0123456789abcdef01234567",\
                "html_url":"https://github.com/acme/releaseflow/pull/%d","user":{"login":"mai-dev"},\
                "base":{"ref":"main"},"labels":[]},"repository":{"full_name":"acme/releaseflow"}}"""
                .formatted(number, number, title, number);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(webhook.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        mockMvc.perform(post(webhook.path())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.getBytes(StandardCharsets.UTF_8))
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", UUID.randomUUID().toString())
                        .header("X-Hub-Signature-256", signature))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("recorded"));
    }

    private Map<String, Object> action() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT status, claimed_at, completed_at FROM automation_action_runs");
        return rows.size() == 1 ? rows.getFirst() : Map.of();
    }

    private Map<String, Object> job(int pullRequestNumber) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT job.status, job.claimed_at, job.completed_at
                FROM change_processing_jobs job JOIN changes change ON change.id = job.change_id
                WHERE change.pull_request_number = ?""", pullRequestNumber);
        return rows.size() == 1 ? rows.getFirst() : Map.of();
    }

    private static Instant instant(Map<String, Object> row, String column) {
        return ((Timestamp) row.get(column)).toInstant();
    }

    private static void awaitUntil(String what, Supplier<Boolean> condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(PATIENCE);
        while (!condition.get()) {
            if (Instant.now().isAfter(deadline)) {
                fail("Waited %s for %s.".formatted(PATIENCE, what));
            }
            Thread.sleep(20);
        }
    }

    private record Webhook(String path, String secret) {
    }
}
