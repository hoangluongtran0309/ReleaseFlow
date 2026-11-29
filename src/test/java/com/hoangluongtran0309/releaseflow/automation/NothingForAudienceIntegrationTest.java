package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An action whose note has nothing for its audience is skipped, decided from the release's
 * changes when the action runs, unless a person wrote the note (ADR-0035 and ADR-0044,
 * amended 2026-11-19).
 */
class NothingForAudienceIntegrationTest extends AutomationIntegrationTestBase {

    /** Nothing concerns end users or support; operators and contributors read it in full. */
    private static final String NOTHING_FOR_END_USERS = """
            {"end_user":{"relevance":"NONE","headline":"","body":""},
             "support":{"relevance":"NONE","headline":"","body":""},
             "operator":{"relevance":"FULL","headline":"","body":"Exports queue in the background."},
             "contributor":{"relevance":"FULL","headline":"","body":"Call ExportJob instead."}}""";

    /** Nothing concerns anybody. */
    private static final String NOTHING_FOR_ANYBODY = """
            {"end_user":{"relevance":"NONE","headline":"","body":""},
             "support":{"relevance":"NONE","headline":"","body":""},
             "operator":{"relevance":"NONE","headline":"","body":""},
             "contributor":{"relevance":"NONE","headline":"","body":""}}""";

    @Autowired
    private AutomationTriggerWorker triggerWorker;

    @Autowired
    private MeterRegistry registry;

    private int changeNumber = 100;

    @Test
    void skipsAnActionWhoseNoteHasNothingForItsAudienceAndDeliversTheOneBehindIt() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID operator = audienceId(owner, "operator");
        UUID ruleId = createdRuleId(createRule(owner, """
                {"name":"Announce","triggerType":"RELEASE_PUBLISHED","projectId":"%s","actions":[
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%s","language":"en"},
                  {"actionType":"SLACK","audienceId":"%s","language":"en","secret":"%s"}]}
                """.formatted(projectId, endUser, operator, slackWebhook())).andExpect(status().isCreated()));
        // Nothing about a rule says whether a release will have something for its audiences.
        enable(owner, ruleId).andExpect(status().isOk());
        double deliveriesBefore = deliveries();

        UUID releaseId = publish(owner, projectId, approvedReleaseWith(owner, projectId, "1.4.1", false, NOTHING_FOR_END_USERS));
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs").session(owner.session()))
                .andExpect(jsonPath("$.items[0].releaseId").value(releaseId.toString()))
                .andExpect(jsonPath("$.items[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.items[0].actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.items[0].actions[0].errorCode").value("nothing_for_audience"))
                .andExpect(jsonPath("$.items[0].actions[0].externalReference").doesNotExist())
                .andExpect(jsonPath("$.items[0].actions[1].status").value("SUCCEEDED"));
        // No public entry that only says nothing concerns its reader, and only the one
        // delivery that was made is counted.
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM public_changelog_entries", Integer.class))
                .isZero();
        assertThat(SLACK.messages()).hasSize(1);
        assertThat(SLACK.messages().getFirst()).contains("Exports queue in the background.");
        assertThat(deliveries()).isEqualTo(deliveriesBefore + 1);

        // The run page says why, in both interface languages.
        mockMvc.perform(get("/automation").session(owner.session()))
                .andExpect(content().string(containsString("nothing_for_audience")))
                .andExpect(content().string(containsString(
                        "Nothing in this release concerns its audience, so nothing was sent; the actions after it still ran.")));
        mockMvc.perform(get("/automation").param("lang", "vi").session(owner.session()))
                .andExpect(content().string(containsString(
                        "Release này không có thay đổi nào liên quan tới audience của nó, nên không gửi gì;"
                                + " các Action sau nó vẫn chạy.")));
    }

    @Test
    void approvedPageAndApiNameTheActionsThatThePublicationWorkerThenSkipsFailsOrNeverReaches() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID project = createProject(owner);
        UUID release = approvedReleaseWith(owner, project, "1.4.1", false, NOTHING_FOR_END_USERS);
        UUID endUser = audienceId(owner, "end_user");
        UUID operator = audienceId(owner, "operator");
        // Both were added after approval. Retirement wins even over a genuinely absent note.
        UUID retiring = createAudience(owner, "retiring", "Retiring audience");
        UUID partners = createAudience(owner, "partners", "Partners");
        // The missing Partners note fails; behind it, one action would skip and one would deliver.
        UUID rule = createdRuleId(createRule(owner, """
                {"name":"All projects","triggerType":"RELEASE_PUBLISHED","actions":[
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%1$s","language":"en"},
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%1$s","language":"en"},
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%2$s","language":"en"},
                  {"actionType":"SLACK","audienceId":"%3$s","language":"en","secret":"%5$s"},
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%4$s","language":"en"},
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%2$s","language":"en"},
                  {"actionType":"SLACK","audienceId":"%3$s","language":"en","secret":"%5$s"}]}
                """.formatted(endUser, retiring, operator, partners, slackWebhook())).andExpect(status().isCreated()));
        enable(owner, rule).andExpect(status().isOk());
        // A failure stops only its own rule: the next one is decided as usual.
        UUID second = createdRuleId(createRule(owner, """
                {"name":"Second","triggerType":"RELEASE_PUBLISHED","projectId":"%s","actions":[
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%s","language":"en"}]}
                """.formatted(project, endUser)).andExpect(status().isCreated()));
        enable(owner, second).andExpect(status().isOk());

        UUID otherProject = createProject(owner, "Other project");
        for (String body : List.of(slackRule("Another project", "RELEASE_PUBLISHED", otherProject, endUser, "en"),
                slackRule("By hand", "MANUAL", project, endUser, "en"))) {
            enable(owner, createdRuleId(createRule(owner, body).andExpect(status().isCreated())))
                    .andExpect(status().isOk());
        }
        createRule(owner, slackRule("Disabled", "RELEASE_PUBLISHED", project, endUser, "en"))
                .andExpect(status().isCreated());
        Owner neighbor = registerAndLogin("neighbor@example.com", "Other admin");
        enable(neighbor, createdRuleId(createRule(neighbor, slackRule("Private", "RELEASE_PUBLISHED", null,
                audienceId(neighbor, "end_user"), "en")).andExpect(status().isCreated()))).andExpect(status().isOk());

        String path = "/projects/" + project + "/releases/" + release;
        // Before it retires, the new audience has no note either, so the rule stops there.
        String before = mockMvc.perform(get("/api" + path).session(owner.session()))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(before, "$.publicationActionWarnings[*].outcome")).containsExactly(
                "SKIPPED", "SKIPPED", "FAILED", "NOT_REACHED", "NOT_REACHED", "NOT_REACHED", "NOT_REACHED", "SKIPPED");
        mockMvc.perform(post("/api/audiences/{id}/retire", retiring).session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        var reader = member(owner.organizationId(), "reader@example.com");
        String api = mockMvc.perform(get("/api" + path).session(reader))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> warnings = JsonPath.read(api, "$.publicationActionWarnings");
        assertThat(warnings).extracting(w -> w.get("outcome")).containsExactly(
                "SKIPPED", "SKIPPED", "SKIPPED", "FAILED", "NOT_REACHED", "NOT_REACHED", "SKIPPED");
        assertThat(warnings).extracting(w -> w.get("reason")).containsExactly("nothing_for_audience",
                "nothing_for_audience", "audience_retired", "release_note_missing", null, null, "nothing_for_audience");
        assertThat(warnings).extracting(w -> w.get("position")).containsExactly(0, 1, 2, 4, 5, 6, 0);
        assertThat(warnings).extracting(w -> w.get("stopsLaterActions"))
                .containsExactly(false, false, false, true, false, false, false);
        assertThat(warnings).extracting(w -> w.get("audienceName")).containsSubsequence(
                "Retiring audience", "Partners", "Retiring audience");
        assertThat(warnings.subList(0, 6)).allSatisfy(w -> assertThat(w)
                .containsEntry("ruleId", rule.toString()).containsEntry("language", "en"));
        assertThat(warnings.getLast()).containsEntry("ruleId", second.toString());
        List<String> ids = warnings.stream().map(w -> (String) w.get("ruleActionId")).toList();
        List<String> notReached = warnings.stream().filter(w -> "NOT_REACHED".equals(w.get("outcome")))
                .map(w -> (String) w.get("ruleActionId")).toList();
        String html = mockMvc.perform(get(path).session(reader))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<MatchResult> rows = Pattern.compile("<li data-rule-action-id=\"([^\"]+)\">(.*?)</li>", Pattern.DOTALL)
                .matcher(html).results().toList();
        assertThat(rows).extracting(row -> row.group(1)).containsExactlyElementsOf(ids);
        assertThat(rows.get(3).group(2)).contains("Would fail. This release has no note",
                "If the run reaches this action, later actions in this rule will not run.");
        assertThat(rows.subList(4, 6)).allSatisfy(row -> assertThat(row.group(2))
                .contains("The run stops at the missing note above, so this action stays pending and is never attempted.")
                .doesNotContain("Would skip"));
        assertThat(rows.getLast().group(2)).contains("Would skip. Nothing");
        assertThat(Pattern.compile("Retrying the run sends the failed action again").matcher(html).results())
                .hasSize(1);
        assertThat(html).contains("Would skip. This audience is retired.")
                .doesNotContain("href=\"/automation/" + rule + "\"");
        mockMvc.perform(get(path).param("lang", "vi").session(reader))
                .andExpect(content().string(containsString("Sẽ không chạy. Lượt chạy dừng ở Action thiếu Release note")))
                .andExpect(content().string(containsString("Chạy lại lượt chạy sẽ gửi lại Action thất bại")));

        publish(owner, project, release);
        deliverEverything();
        String runs = mockMvc.perform(get("/api/automation/runs").session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> stopped = JsonPath.read(runs, "$.items[?(@.ruleId == '" + rule + "')]");
        assertThat(stopped).singleElement().satisfies(run -> assertThat(run).containsEntry("status", "FAILED"));
        List<Map<String, Object>> actions = JsonPath.read(runs, "$.items[?(@.ruleId == '" + rule + "')].actions[*]");
        List<Map<String, Object>> secondActions =
                JsonPath.read(runs, "$.items[?(@.ruleId == '" + second + "')].actions[*]");
        List<Map<String, Object>> all = new ArrayList<>(actions);
        all.addAll(secondActions);
        var decided = all.stream().filter(action -> action.get("errorCode") != null).toList();
        List<Map<String, Object>> predicted = warnings.stream().filter(w -> w.get("reason") != null).toList();
        assertThat(decided).extracting(action -> action.get("ruleActionId"))
                .containsExactlyElementsOf(predicted.stream().map(w -> w.get("ruleActionId")).toList());
        for (int i = 0; i < predicted.size(); i++) {
            assertThat(decided.get(i)).containsEntry("status", predicted.get(i).get("outcome"))
                    .containsEntry("errorCode", predicted.get(i).get("reason"));
        }
        assertThat(actions.get(3)).containsEntry("status", "SUCCEEDED");
        // Exactly the two actions listed as not reached were never attempted.
        var unattempted = all.stream().filter(action -> "PENDING".equals(action.get("status"))).toList();
        assertThat(unattempted).extracting(action -> action.get("ruleActionId")).containsExactlyElementsOf(notReached);
        assertThat(unattempted).allSatisfy(action -> assertThat(action).containsEntry("attempts", 0));
        assertThat(all).filteredOn(action -> (Integer) action.get("attempts") == 0).hasSize(2);
        assertThat(SLACK.messages()).hasSize(1);
        mockMvc.perform(get("/api" + path).session(reader)).andExpect(jsonPath("$.publicationActionWarnings").isEmpty());
    }

    @Test
    void aPublicationThatConcernsItsAudienceHasNoWarningAndDelivers() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID project = createProject(owner);
        UUID rule = createdRuleId(createRule(owner, slackRule("Announce", "RELEASE_PUBLISHED", project,
                audienceId(owner, "end_user"), "en")).andExpect(status().isCreated()));
        enable(owner, rule).andExpect(status().isOk());
        // A breaking change concerns every audience, even one whose narrative says NONE.
        UUID release = approvedReleaseWith(owner, project, "2.0.0", true, NOTHING_FOR_ANYBODY);
        String path = "/projects/" + project + "/releases/" + release;
        mockMvc.perform(get("/api" + path).session(owner.session()))
                .andExpect(jsonPath("$.publicationActionWarnings").isEmpty());
        mockMvc.perform(get(path).session(owner.session())).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("publication-action-warnings"))));
        publish(owner, project, release);
        deliverEverything();
        assertThat(SLACK.messages()).hasSize(1);
    }

    @Test
    void anExistingTranslationWaitsForReadinessAndAPersonsEditAppliesOnlyToItsLanguage() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID project = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        mockMvc.perform(put("/api/organization/release-languages").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());
        UUID rule = createdRuleId(createRule(owner, """
                {"name":"Both languages","triggerType":"RELEASE_PUBLISHED","projectId":"%s","actions":[
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%s","language":"en"},
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%s","language":"vi"}]}
                """.formatted(project, endUser, endUser)).andExpect(status().isCreated()));
        enable(owner, rule).andExpect(status().isOk());
        UUID release = approvedReleaseWith(owner, project, "1.4.1", false, NOTHING_FOR_END_USERS);
        String path = "/api/projects/" + project + "/releases/" + release;
        String api = mockMvc.perform(get(path).session(owner.session()))
                .andExpect(jsonPath("$.publicationActionWarnings.length()").value(1))
                .andExpect(jsonPath("$.publicationActionWarnings[0].language").value("en"))
                .andReturn().getResponse().getContentAsString();
        List<String> translations = JsonPath.read(api, "$.notes[?(@.language == 'vi')].id");
        assertThat(translations).isNotEmpty();
        for (String id : translations) {
            mockMvc.perform(put(path + "/notes/" + id).session(owner.session()).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"# Nội dung đã duyệt\"}"))
                    .andExpect(status().isOk());
        }
        String preview = mockMvc.perform(get(path).session(owner.session()))
                .andExpect(jsonPath("$.publicationActionWarnings.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        publish(owner, project, release);
        deliverEverything();
        mockMvc.perform(get("/api/automation/runs").session(owner.session()))
                .andExpect(jsonPath("$.items[0].actions[0].ruleActionId")
                        .value(JsonPath.<String>read(preview, "$.publicationActionWarnings[0].ruleActionId")))
                .andExpect(jsonPath("$.items[0].actions[0].errorCode").value("nothing_for_audience"))
                .andExpect(jsonPath("$.items[0].actions[1].status").value("SUCCEEDED"));
    }

    @Test
    void skipsTheSameWayWhenAPersonRunsTheRuleAndWhenItsScheduleFires() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID releaseId = publish(owner, projectId, approvedReleaseWith(owner, projectId, "1.4.1", false, NOTHING_FOR_END_USERS));
        UUID byHand = createdRuleId(createRule(owner, slackRule("Tell users", "MANUAL", projectId, endUser, "en"))
                .andExpect(status().isCreated()));
        enable(owner, byHand).andExpect(status().isOk());
        UUID scheduled = createdRuleId(createRule(owner,
                cronRule("Weekly digest", projectId, endUser, releaseId, "0 0 9 * * *", "Europe/Berlin"))
                .andExpect(status().isCreated()));
        enable(owner, scheduled).andExpect(status().isOk());
        double deliveriesBefore = deliveries();

        UUID manualRun = run(owner, byHand, releaseId);
        deliverEverything();
        setNextFireAt(scheduled, Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MICROS));
        assertThat(triggerWorker.processOne()).isTrue();
        deliverEverything();

        // Every action of each run was skipped, and each run succeeded with nothing delivered.
        mockMvc.perform(get("/api/automation/runs/{runId}", manualRun).session(owner.session()))
                .andExpect(jsonPath("$.triggerType").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("nothing_for_audience"));
        mockMvc.perform(get("/api/automation/runs").session(owner.session()))
                .andExpect(jsonPath("$.items[0].triggerType").value("SCHEDULED_CRON"))
                .andExpect(jsonPath("$.items[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.items[0].actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.items[0].actions[0].errorCode").value("nothing_for_audience"));
        assertThat(SLACK.messages()).isEmpty();
        assertThat(deliveries()).isEqualTo(deliveriesBefore);
        // A skipped action attempted nothing, so there is nothing to retry.
        mockMvc.perform(post("/api/automation/runs/{runId}/retry", manualRun).session(owner.session()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("automation_run_not_retryable"));
    }

    @Test
    void deliversANoteAPersonWroteAsWrittenThoughNothingConcernsItsAudience() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, slackRule("Tell users", "MANUAL", projectId, endUser, "en"))
                .andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = approvedReleaseWith(owner, projectId, "1.4.1", false, NOTHING_FOR_END_USERS);

        String notes = mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}/notes", projectId, releaseId)
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> endUserNote = JsonPath.read(notes, "$[?(@.audienceCode == 'end_user')].id");
        mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}/notes/{noteId}",
                                projectId, releaseId, endUserNote.getFirst())
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"# Release 1.4.1\\n\\nExports are quicker; nothing changes for you.\\n\"}"))
                .andExpect(status().isOk());
        publish(owner, projectId, releaseId);

        UUID runId = run(owner, ruleId, releaseId);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{runId}", runId).session(owner.session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].status").value("SUCCEEDED"));
        assertThat(SLACK.messages()).hasSize(1);
        assertThat(SLACK.messages().getFirst()).contains("Exports are quicker; nothing changes for you.");
    }

    @Test
    void deliversABreakingChangeASecurityChangeForThoseItAlwaysConcernsAndAChangeWithoutANarrative() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID operator = audienceId(owner, "operator");
        UUID ruleId = createdRuleId(createRule(owner, """
                {"name":"Announce","triggerType":"MANUAL","projectId":"%s","actions":[
                  {"actionType":"SLACK","audienceId":"%s","language":"en","secret":"%s"},
                  {"actionType":"SLACK","audienceId":"%s","language":"en","secret":"%s"}]}
                """.formatted(projectId, endUser, slackWebhook(), operator, slackWebhook())).andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());

        // A breaking change is in every note, whatever its relevance.
        UUID breaking = publish(owner, projectId, approvedReleaseWith(owner, projectId, "2.0.0", true, NOTHING_FOR_ANYBODY));
        UUID breakingRun = run(owner, ruleId, breaking);
        // A security change concerns operators even when it is none for them, and not end users.
        UUID security = publish(owner, projectId, approvedSecurityReleaseWith(owner, projectId, "2.0.1", NOTHING_FOR_ANYBODY));
        UUID securityRun = run(owner, ruleId, security);
        // A change with no narrative for the audience concerns it.
        UUID unnarrated = publish(owner, projectId, approvedReleaseWith(owner, projectId, "2.0.2", false, null));
        UUID unnarratedRun = run(owner, ruleId, unnarrated);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{runId}", breakingRun).session(owner.session()))
                .andExpect(jsonPath("$.actions[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[1].status").value("SUCCEEDED"));
        mockMvc.perform(get("/api/automation/runs/{runId}", securityRun).session(owner.session()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("nothing_for_audience"))
                .andExpect(jsonPath("$.actions[1].status").value("SUCCEEDED"));
        mockMvc.perform(get("/api/automation/runs/{runId}", unnarratedRun).session(owner.session()))
                .andExpect(jsonPath("$.actions[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[1].status").value("SUCCEEDED"));
        assertThat(SLACK.messages()).hasSize(5);
    }

    @Test
    void readsTheChangesAsTheyAreWhenTheActionRunsSoAReviewAfterPublicationCanSkipANoteThatListsAChange()
            throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, slackRule("Tell users", "MANUAL", projectId, endUser, "en"))
                .andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = publish(owner, projectId, approvedReleaseWith(owner, projectId, "2.0.0", true, NOTHING_FOR_ANYBODY));
        UUID changeId = jdbcTemplate.queryForObject(
                "SELECT change_id FROM release_changes WHERE release_id = ?", UUID.class, releaseId);

        // The known limit of ADR-0035's amendment: the published note keeps the breaking
        // change it was written with, but a review clears the flag afterwards, so nothing
        // concerns end users by the time the action runs.
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"feature\",\"breaking\":false}"))
                .andExpect(status().isOk());
        UUID runId = run(owner, ruleId, releaseId);
        deliverEverything();

        mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}/notes", projectId, releaseId)
                        .session(owner.session()))
                .andExpect(jsonPath("$[?(@.audienceCode == 'end_user')].content",
                        hasItem(containsString("The inbox lists new changes."))));
        mockMvc.perform(get("/api/automation/runs/{runId}", runId).session(owner.session()))
                .andExpect(jsonPath("$.actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("nothing_for_audience"));
        assertThat(SLACK.messages()).isEmpty();
    }

    @Test
    void aRetiredAudienceKeepsItsOwnReasonAndAMissingNoteStillFails() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID releaseId = approvedReleaseWith(owner, projectId, "1.4.1", false, NOTHING_FOR_END_USERS);
        // Added after approval, so the release has no note for it, though the change says
        // it concerns nobody there either.
        UUID partners = createAudience(owner, "partners", "Partners");
        UUID changeId = jdbcTemplate.queryForObject(
                "SELECT change_id FROM release_changes WHERE release_id = ?", UUID.class, releaseId);
        TestChanges.summarize(jdbcTemplate, changeId, "Tables export as CSV.", NOTHING_FOR_END_USERS.replace(
                "{\"end_user\"", "{\"partners\":{\"relevance\":\"NONE\",\"headline\":\"\",\"body\":\"\"},\"end_user\""));
        publish(owner, projectId, releaseId);
        UUID ruleId = createdRuleId(createRule(owner, """
                {"name":"Announce","triggerType":"MANUAL","projectId":"%s","actions":[
                  {"actionType":"SLACK","audienceId":"%s","language":"en","secret":"%s"},
                  {"actionType":"SLACK","audienceId":"%s","language":"en","secret":"%s"}]}
                """.formatted(projectId, endUser, slackWebhook(), partners, slackWebhook())).andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        mockMvc.perform(post("/api/audiences/{id}/retire", endUser).session(owner.session()).with(csrf()))
                .andExpect(status().isOk());

        UUID runId = run(owner, ruleId, releaseId);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{runId}", runId).session(owner.session()))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("audience_retired"))
                .andExpect(jsonPath("$.actions[1].status").value("FAILED"))
                .andExpect(jsonPath("$.actions[1].errorCode").value("release_note_missing"));
        assertThat(SLACK.messages()).isEmpty();
    }

    /**
     * An approved release of one change, with the narratives given, or none when null. A
     * breaking change needs review, which approving the release records.
     */
    @Test
    void deliversARevisionAPersonWroteAndSkipsOneRenderedFromChangesThatConcernNobody() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, slackRule("Tell users", "MANUAL", projectId, endUser, "en"))
                .andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());

        // ADR-0046, amended 2026-11-20: a revision written by hand is a note a person wrote.
        UUID handReleaseId = publish(owner, projectId,
                approvedReleaseWith(owner, projectId, "1.4.1", false, NOTHING_FOR_END_USERS));
        UUID handNote = endUserNote(owner, projectId, handReleaseId);
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions",
                        projectId, handReleaseId, handNote)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"corrects\":1,\"content\":\"# Release 1.4.1\\n\\nExports are quicker for you.\\n\","
                                + "\"reason\":\"Say what users notice.\"}"))
                .andExpect(status().isCreated());
        UUID handRun = run(owner, ruleId, handReleaseId);

        // A revision rendered again from changes that now concern nobody says so, and is skipped.
        UUID renderedReleaseId = publish(owner, projectId,
                approvedReleaseWith(owner, projectId, "2.0.0", true, NOTHING_FOR_ANYBODY));
        UUID changeId = jdbcTemplate.queryForObject(
                "SELECT change_id FROM release_changes WHERE release_id = ?", UUID.class, renderedReleaseId);
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"feature\",\"breaking\":false}"))
                .andExpect(status().isOk());
        UUID renderedNote = endUserNote(owner, projectId, renderedReleaseId);
        String preview = mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/correction-preview",
                        projectId, renderedReleaseId, renderedNote)
                        .session(owner.session()).param("origin", "RENDERED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andReturn().getResponse().getContentAsString();
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/notes/{noteId}/revisions",
                        projectId, renderedReleaseId, renderedNote)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"origin\":\"RENDERED\",\"corrects\":1,\"previewHash\":\"%s\",\"reason\":\"Not breaking.\"}"
                                .formatted(JsonPath.<String>read(preview, "$.previewHash"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.origin").value("RENDERED"));
        UUID renderedRun = run(owner, ruleId, renderedReleaseId);
        deliverEverything();

        mockMvc.perform(get("/api/automation/runs/{runId}", handRun).session(owner.session()))
                .andExpect(jsonPath("$.actions[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.actions[0].noteRevision").value(2));
        mockMvc.perform(get("/api/automation/runs/{runId}", renderedRun).session(owner.session()))
                .andExpect(jsonPath("$.actions[0].status").value("SKIPPED"))
                .andExpect(jsonPath("$.actions[0].errorCode").value("nothing_for_audience"));
        assertThat(SLACK.messages()).hasSize(1);
        assertThat(SLACK.messages().getFirst()).contains("Exports are quicker for you.");

        // A new publication rule would skip the rendered revision on a first delivery.
        // This release has already been published, so only its history belongs on the page.
        enable(owner, createdRuleId(createRule(owner, slackRule("On publish", "RELEASE_PUBLISHED", projectId,
                endUser, "en")).andExpect(status().isCreated()))).andExpect(status().isOk());
        String path = "/projects/" + projectId + "/releases/" + renderedReleaseId;
        mockMvc.perform(get("/api" + path).session(owner.session()))
                .andExpect(jsonPath("$.publicationActionWarnings").isEmpty());
        mockMvc.perform(get(path).session(owner.session())).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("publication-action-warnings"))));
    }

    private UUID endUserNote(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        String notes = mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}/notes", projectId, releaseId)
                        .session(owner.session()))
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(notes, "$[?(@.audienceCode == 'end_user')].id");
        return UUID.fromString(ids.getFirst());
    }

    private UUID approvedReleaseWith(Owner owner, UUID projectId, String version, boolean breaking, String narratives)
            throws Exception {
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, changeNumber++,
                "feat(ui): add the inbox", "FEATURE", breaking, breaking, null);
        if (narratives != null) {
            TestChanges.summarize(jdbcTemplate, change, "The inbox lists new changes.", narratives);
        }
        return approvedRelease(owner, projectId, version);
    }

    private UUID approvedSecurityReleaseWith(Owner owner, UUID projectId, String version, String narratives)
            throws Exception {
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, changeNumber++,
                "fix(auth): expire stale sessions", "FIX", false, true, null);
        TestChanges.markSecurity(jdbcTemplate, change);
        TestChanges.summarize(jdbcTemplate, change, "Stale sessions expire.", narratives);
        return approvedRelease(owner, projectId, version);
    }

    private UUID publish(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/publish", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        return releaseId;
    }

    private UUID run(Owner owner, UUID ruleId, UUID releaseId) throws Exception {
        String body = mockMvc.perform(post("/api/automation/rules/{ruleId}/execute", ruleId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"releaseId\":\"%s\",\"requestId\":\"%s\"}".formatted(releaseId, UUID.randomUUID())))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    // Every delivery counted, whatever set it off and however it ended. Counters live as
    // long as the process, so a test compares against what it read first.
    private double deliveries() {
        return registry.find(AutomationMetrics.EXECUTIONS).counters().stream().mapToDouble(Counter::count).sum();
    }
}
