package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.JiraStub;
import com.hoangluongtran0309.releaseflow.support.LinearStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ADR-0041 through the release: each linked issue read again when review is requested, a note
 * that shows an open status only when a person accepts it, and folding a tracker change into a
 * code change of the same release.
 */
class LinkedIssuesAtReviewIntegrationTest extends PostgreSqlIntegrationTest {

    private static final JiraStub JIRA = JiraStub.start();
    private static final LinearStub LINEAR = LinearStub.start();
    private static final String TEAM = "11111111-1111-4111-8111-111111111111";
    private static final String WORKSPACE = "22222222-2222-4222-8222-222222222222";
    // An audience that prints each linked issue, its status only when there is one to show.
    // A reject in a fold says why, as an exclusion does (ADR-0041, amended 2026-11-30).
    private static final String REASON = "Tracked by the pull request, which carries the release-note entry.";
    private static final String TEMPLATE = "- {{whatChanged}}{{#linkedIssues}} [{{key}}]{{#status}} ({{status}}){{/status}}{{/linkedIssues}}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LinkedIssueReadWorker readWorker;

    // Real in every test; the race tests hold one thread inside a call to it (#119).
    @MockitoSpyBean
    private ReleaseLinkedIssueRepository linkedIssueRows;

    // Real in every test; the fold race holds a fold inside its look-up of the pair (ADR-0048).
    @MockitoSpyBean
    private ReleaseFoldDecisionRepository foldRows;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.jira.api-base-url", JIRA::baseUrl);
        registry.add("releaseflow.jira.timeout", () -> "PT2S");
        registry.add("releaseflow.linear.api-base-url", LINEAR::baseUrl);
        registry.add("releaseflow.linear.timeout", () -> "PT2S");
    }

    @AfterAll
    static void stopStubs() {
        JIRA.close();
        LINEAR.close();
    }

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        JIRA.reset();
        LINEAR.reset();
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, "
                + "automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, "
                + "release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, "
                + "release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM duplicate_candidates");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM integration_sources");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void eachLinkedIssueIsReadAtReviewAndANoteShowsAnOpenStatusOnlyOnceAccepted() throws Exception {
        Workspace workspace = workspace();
        UUID change = code(workspace, 1, "feat: export tables as CSV files", """
                [{"key":"APP-7","title":"Export tables","type":"Story","status":"In Progress","url":"https://acme.atlassian.net/browse/APP-7","tracker":"JIRA","statusCategory":"open"},
                 {"key":"APP-8","title":"Stream rows","type":"Task","status":"Done","url":"https://acme.atlassian.net/browse/APP-8"}]""");
        String release = draft(workspace, "1.0.0", change);

        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM linked_issue_reads", String.class)).isEqualTo("PENDING");
        // As of review, APP-7 is finished and APP-8 has been reopened.
        JIRA.respondWithIssue("APP-7", "Export tables", "Story", "Done", "");
        JIRA.respondWithIssue("APP-8", "Stream rows", "Task", "In Progress", "");
        drainReads();

        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.linkedIssueRead").value("SUCCEEDED"))
                .andExpect(jsonPath("$.linkedIssues[0].key").value("APP-7"))
                .andExpect(jsonPath("$.linkedIssues[0].recordedStatus").value("In Progress"))
                .andExpect(jsonPath("$.linkedIssues[0].statusAtReview").value("Done"))
                .andExpect(jsonPath("$.linkedIssues[0].open").value(false))
                .andExpect(jsonPath("$.linkedIssues[1].key").value("APP-8"))
                .andExpect(jsonPath("$.linkedIssues[1].status").value("In Progress"))
                .andExpect(jsonPath("$.linkedIssues[1].open").value(true))
                .andExpect(jsonPath("$.linkedIssues[1].accepted").value(false));
        mockMvc.perform(get(release.substring("/api".length())).session(workspace.admin()))
                .andExpect(content().string(containsString("id=\"open-linked-issues\"")))
                .andExpect(content().string(containsString("Status: In Progress")))
                .andExpect(content().string(containsString("Show this status")));

        approveAll(workspace, release, change);
        assertThat(note(release)).contains("- export tables as CSV files [APP-7] (Done) [APP-8]\n");

        // A status read since the page was loaded is never accepted on the person's behalf.
        send(workspace.admin(), post(release + "/linked-issues/acceptance"),
                Map.of("tracker", "JIRA", "key", "APP-8", "status", "In Review"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("linked_issue_status_changed"));
        send(workspace.admin(), post(release + "/linked-issues/acceptance"),
                Map.of("tracker", "JIRA", "key", "APP-99", "status", "Done"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("linked_issue_not_found"));
        send(workspace.member(), post(release + "/linked-issues/acceptance"),
                Map.of("tracker", "JIRA", "key", "APP-8", "status", "In Progress"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedIssues[1].accepted").value(true))
                .andExpect(jsonPath("$.linkedIssues[1].accepterName").value("Member"));
        assertThat(note(release)).as("an approved release's notes follow the acceptance")
                .contains("- export tables as CSV files [APP-7] (Done) [APP-8] (In Progress)\n");

        send(workspace.admin(), post(release + "/publish"), null).andExpect(status().isOk());
        send(workspace.admin(), post(release + "/linked-issues/acceptance"),
                Map.of("tracker", "JIRA", "key", "APP-8", "status", "In Progress"))
                .andExpect(status().isConflict());
    }

    @Test
    void theReviewTabListsEachAcceptedOpenStatusWithWhoAcceptedItUnderTheirNameThen() throws Exception {
        Workspace workspace = workspace();
        UUID change = code(workspace, 1, "feat: preview a retention policy", """
                [{"key":"APP-53","title":"Retention preview","type":"Story","status":"In Progress","url":"https://acme.atlassian.net/browse/APP-53","tracker":"JIRA","statusCategory":"open"}]""");
        String release = draft(workspace, "1.0.0", change);
        String page = release.substring("/api".length());
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        JIRA.respondWithIssue("APP-53", "Retention preview", "Story", "In Progress", "");
        drainReads();
        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(containsString("id=\"open-linked-issues\"")))
                .andExpect(content().string(not(containsString("id=\"accepted-linked-issues\""))));

        send(workspace.member(), post(release + "/linked-issues/acceptance"),
                Map.of("tracker", "JIRA", "key", "APP-53", "status", "In Progress"))
                .andExpect(status().isOk());
        // The page keeps the name the person had when they accepted it.
        jdbcTemplate.update("UPDATE app_users SET display_name = 'Member Renamed' WHERE email = 'member@acme.test'");
        String acceptedAt = JsonPath.read(send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.linkedIssues[0].key").value("APP-53"))
                .andExpect(jsonPath("$.linkedIssues[0].status").value("In Progress"))
                .andExpect(jsonPath("$.linkedIssues[0].open").value(true))
                .andExpect(jsonPath("$.linkedIssues[0].accepted").value(true))
                .andExpect(jsonPath("$.linkedIssues[0].accepterName").value("Member"))
                .andReturn().getResponse().getContentAsString(), "$.linkedIssues[0].acceptedAt");
        String shown = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", java.util.Locale.ENGLISH)
                .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.parse(acceptedAt)) + " UTC";

        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(not(containsString("id=\"open-linked-issues\""))))
                .andExpect(content().string(containsString("id=\"accepted-linked-issues\"")))
                .andExpect(content().string(containsString("Open statuses the notes show")))
                .andExpect(content().string(containsString("id=\"accepted-issue-JIRA-APP-53\"")))
                .andExpect(content().string(containsString(">APP-53</a>")))
                .andExpect(content().string(containsString("The notes print: In Progress")))
                .andExpect(content().string(containsString("Accepted by Member on")))
                .andExpect(content().string(not(containsString("Member Renamed"))))
                .andExpect(content().string(containsString("datetime=\"" + acceptedAt + "\"")))
                .andExpect(content().string(containsString(shown)));
        mockMvc.perform(get(page).session(workspace.admin()).cookie(new jakarta.servlet.http.Cookie("releaseflow_lang", "vi")))
                .andExpect(content().string(containsString("Trạng thái chưa hoàn tất mà note hiển thị")))
                .andExpect(content().string(containsString("Note ghi: In Progress")))
                .andExpect(content().string(containsString("Được Member chấp nhận lúc")));

        // Approved, the list stays; the notes print the status it names.
        approveAll(workspace, release, change);
        assertThat(note(release)).contains("[APP-53] (In Progress)");
        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(containsString("id=\"accepted-issue-JIRA-APP-53\"")));

        // Published, the release is no longer reviewed, so the list is gone.
        send(workspace.admin(), post(release + "/publish"), null).andExpect(status().isOk());
        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(not(containsString("id=\"accepted-linked-issues\""))));
    }

    @Test
    void anAcceptedStatusLeavesTheListWhenAReadAtTheNextReviewFindsAnother() throws Exception {
        Workspace workspace = workspace();
        UUID change = code(workspace, 1, "feat: preview a retention policy", """
                [{"key":"APP-53","title":"Retention preview","type":"Story","status":"In Progress","url":"https://acme.atlassian.net/browse/APP-53","tracker":"JIRA","statusCategory":"open"}]""");
        String release = draft(workspace, "1.0.0", change);
        String page = release.substring("/api".length());
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        JIRA.respondWithIssue("APP-53", "Retention preview", "Story", "In Progress", "");
        drainReads();
        send(workspace.admin(), post(release + "/linked-issues/acceptance"),
                Map.of("tracker", "JIRA", "key", "APP-53", "status", "In Progress"))
                .andExpect(status().isOk());

        send(workspace.admin(), post(release + "/return-to-draft"), null).andExpect(status().isOk());
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        JIRA.respondWithIssue("APP-53", "Retention preview", "Story", "In Review", "");
        drainReads();

        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.linkedIssues[0].status").value("In Review"))
                .andExpect(jsonPath("$.linkedIssues[0].accepted").value(false))
                .andExpect(jsonPath("$.linkedIssues[0].accepterName").doesNotExist());
        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(containsString("id=\"open-linked-issues\"")))
                .andExpect(content().string(containsString("Status: In Review")))
                .andExpect(content().string(not(containsString("id=\"accepted-linked-issues\""))));
    }

    @Test
    void aReadThatFinishesAfterApprovalRendersTheNotesAgainAndAnUnreadIssueKeepsItsRecordedStatus() throws Exception {
        Workspace workspace = workspace();
        UUID change = code(workspace, 2, "feat: preview the retention policy", """
                [{"key":"APP-9","title":"Retention preview","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-9","tracker":"JIRA","statusCategory":"done"},
                 {"key":"APP-10","title":"Retention docs","type":"Task","status":"In Progress","url":"https://acme.atlassian.net/browse/APP-10","tracker":"JIRA","statusCategory":"open"}]""");
        String release = draft(workspace, "1.1.0", change);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        approveAll(workspace, release, change);
        assertThat(note(release)).as("before the read, the recorded statuses").contains("- preview the retention policy [APP-9] (Done) [APP-10]\n");

        JIRA.respondWithIssue("APP-10", "Retention docs", "Task", "Done", "");
        JIRA.failIssue("APP-9");
        drainReads();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM linked_issue_reads", String.class)).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject("SELECT attempts FROM linked_issue_reads", Integer.class))
                .isEqualTo(LinkedIssueReadWorker.MAX_ATTEMPTS);
        assertThat(JIRA.issueRequests()).filteredOn(request -> request.path().endsWith("/APP-9"))
                .hasSize(LinkedIssueReadWorker.MAX_ATTEMPTS);
        assertThat(note(release)).as("the read after approval renders the notes again")
                .contains("- preview the retention policy [APP-9] (Done) [APP-10] (Done)\n");
        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.linkedIssueRead").value("FAILED"))
                .andExpect(jsonPath("$.linkedIssues[0].read").value(false))
                .andExpect(jsonPath("$.linkedIssues[1].read").value(true));
    }

    @Test
    void aTrackerChangeWhoseKeyACodeChangeHoldsIsSuggestedForFoldingAndRejectedOnAcceptance() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 21, "feat(schedule): Quartz backup schedules", """
                [{"key":"APP-12","title":"Quartz schedules","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-12","tracker":"JIRA","statusCategory":"done"}]""");
        UUID tracker = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        String release = draft(workspace, "0.2.0", code, tracker);
        send(workspace.admin(), post(release + "/request-review"), null)
                .andExpect(jsonPath("$.foldingSuggestions.length()").value(1))
                .andExpect(jsonPath("$.foldingSuggestions[0].trackerReference").value("APP-12"))
                .andExpect(jsonPath("$.foldingSuggestions[0].codeReference").value("#21"))
                .andExpect(jsonPath("$.foldingSuggestions[0].evidence").value("LINKED_KEY"));
        mockMvc.perform(get(release.substring("/api".length())).session(workspace.member()))
                .andExpect(content().string(containsString("id=\"folding-suggestions\"")))
                .andExpect(content().string(containsString("Fold APP-12 into #21")))
                .andExpect(content().string(containsString("#21 names APP-12 as a linked issue.")))
                .andExpect(content().string(not(containsString("Fold, and exclude APP-12 from releases"))));

        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_fold_decision"));
        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(1))
                .andExpect(jsonPath("$.foldingSuggestions.length()").value(0))
                .andExpect(jsonPath("$.foldDecisions[0].decision").value("ACCEPTED"))
                .andExpect(jsonPath("$.foldDecisions[0].removal").value("REJECTED"))
                .andExpect(jsonPath("$.foldDecisions[0].deciderName").value("Member"));
        assertThat(jdbcTemplate.queryForObject("SELECT excluded_at IS NULL FROM changes WHERE id = ?", Boolean.class, tracker))
                .as("rejected, so available again").isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM change_reviews WHERE origin = 'RELEASE_FOLD'", Integer.class))
                .as("a fold that adds no flag reviews nothing (ADR-0048)").isZero();
        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "DISMISS"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("folding_suggestion_not_found"));
    }

    @Test
    void foldDecisionsAreListedByDecisionTimeThenByTrackerChange() throws Exception {
        Workspace workspace = workspace();
        UUID firstCode = code(workspace, 41, "feat(schedule): Quartz backup schedules", """
                [{"key":"APP-12","title":"Quartz schedules","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-12","tracker":"JIRA","statusCategory":"done"}]""");
        UUID secondCode = code(workspace, 42, "feat(restore): restore preview", """
                [{"key":"APP-13","title":"Restore preview","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-13","tracker":"JIRA","statusCategory":"done"}]""");
        UUID firstTracker = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        UUID secondTracker = tracker(workspace, "JIRA", "APP-13", "APP-13: Restore preview",
                "https://acme.atlassian.net/browse/APP-13");
        String release = draft(workspace, "0.2.0", firstCode, secondCode, firstTracker, secondTracker);
        send(workspace.admin(), post(release + "/request-review"), null)
                .andExpect(jsonPath("$.foldingSuggestions.length()").value(2));
        for (UUID[] fold : new UUID[][] {{firstTracker, firstCode}, {secondTracker, secondCode}}) {
            send(workspace.member(), put(release + "/folding-suggestions/" + fold[0] + "/decision"),
                    Map.of("codeChangeId", fold[1].toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                    .andExpect(status().isOk());
        }

        // Decided at different times: the earlier decision comes first, whichever was written first.
        jdbcTemplate.update("UPDATE release_fold_decisions SET decided_at = TIMESTAMPTZ '2026-11-12 09:00:00+00' WHERE tracker_change_id = ?",
                secondTracker);
        jdbcTemplate.update("UPDATE release_fold_decisions SET decided_at = TIMESTAMPTZ '2026-11-12 09:05:00+00' WHERE tracker_change_id = ?",
                firstTracker);
        for (int read = 0; read < 3; read++) {
            send(workspace.admin(), get(release), null)
                    .andExpect(jsonPath("$.foldDecisions[0].trackerChangeId").value(secondTracker.toString()))
                    .andExpect(jsonPath("$.foldDecisions[1].trackerChangeId").value(firstTracker.toString()));
        }

        // Decided at the same instant: the tracker change breaks the tie, in the database's order.
        jdbcTemplate.update("UPDATE release_fold_decisions SET decided_at = TIMESTAMPTZ '2026-11-12 09:00:00+00'");
        List<String> byTracker = jdbcTemplate.queryForList(
                "SELECT tracker_change_id::text FROM release_fold_decisions ORDER BY tracker_change_id", String.class);
        for (int read = 0; read < 3; read++) {
            send(workspace.admin(), get(release), null)
                    .andExpect(jsonPath("$.foldDecisions[0].trackerChangeId").value(byTracker.get(0)))
                    .andExpect(jsonPath("$.foldDecisions[1].trackerChangeId").value(byTracker.get(1)));
        }
    }

    @Test
    void aConfirmedDuplicateIsSuggestedAndOnlyAnAdministratorExcludesWithAReason() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 30, "ci: rotate S3 credentials used by integration tests", null);
        UUID tracker = tracker(workspace, "LINEAR", "OPS-7", "Rotate S3 credentials",
                "https://linear.app/acme/issue/OPS-7/rotate-s3-credentials");
        UUID other = tracker(workspace, "JIRA", "APP-19", "APP-19: Document S3 profiles",
                "https://acme.atlassian.net/browse/APP-19");
        confirmDuplicate(workspace, tracker, code);
        String release = draft(workspace, "0.2.0", code, tracker, other);
        send(workspace.admin(), post(release + "/request-review"), null)
                .andExpect(jsonPath("$.foldingSuggestions.length()").value(1))
                .andExpect(jsonPath("$.foldingSuggestions[0].evidence").value("CONFIRMED_DUPLICATE"))
                .andExpect(jsonPath("$.foldingSuggestions[0].confirmedBy").value("Owner"));

        Map<String, String> exclude = Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "EXCLUDE",
                "reason", "OPS-7 is tracked by #30, which carries the release-note entry.");
        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"), exclude)
                .andExpect(status().isForbidden());
        send(workspace.admin(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "EXCLUDE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_fold_decision"));
        send(workspace.admin(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "EXCLUDE", "reason", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_fold_decision"));
        send(workspace.admin(), put(release + "/folding-suggestions/" + tracker + "/decision"), exclude)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(2))
                .andExpect(jsonPath("$.foldDecisions[0].removal").value("EXCLUDED"));

        assertThat(jdbcTemplate.queryForObject("SELECT exclusion_reason FROM changes WHERE id = ?", String.class, tracker))
                .isEqualTo("OPS-7 is tracked by #30, which carries the release-note entry.");
        String linked = jdbcTemplate.queryForObject("SELECT linked_issues::text FROM changes WHERE id = ?", String.class, code);
        assertThat(JsonPath.<List<String>>read(linked, "$[*].key")).containsExactly("OPS-7");
        assertThat(JsonPath.<List<String>>read(linked, "$[*].tracker")).containsExactly("LINEAR");
        assertThat(JsonPath.<List<String>>read(linked, "$[*].statusCategory")).containsExactly("done");
        assertThat(jdbcTemplate.queryForObject("SELECT linked_context_status FROM changes WHERE id = ?", String.class, code))
                .isEqualTo("COLLECTED");
    }

    @Test
    void aFoldKeepsTheTrackerChangesFlagsAndReadsItsIssueAsOfReview() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 30, "ci: rotate S3 credentials used by integration tests", null);
        UUID tracker = tracker(workspace, "LINEAR", "OPS-7", "Rotate S3 credentials",
                "https://linear.app/acme/issue/OPS-7/rotate-s3-credentials");
        jdbcTemplate.update("UPDATE changes SET security = true WHERE id = ?", tracker);
        confirmDuplicate(workspace, tracker, code);
        String release = draft(workspace, "0.2.0", code, tracker);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        drainReads();
        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.linkedIssueRead").value("SUCCEEDED"))
                .andExpect(jsonPath("$.foldingSuggestions[0].addsSecurity").value(true))
                .andExpect(jsonPath("$.foldingSuggestions[0].addsBreaking").value(false));
        mockMvc.perform(get(release.substring("/api".length())).session(workspace.member()))
                .andExpect(content().string(containsString(
                        "Accepting marks #30 security, as OPS-7 is, and records that as the review of #30.")));

        // Folding records the code change's review, which an Unknown change cannot have as it is.
        jdbcTemplate.update("UPDATE changes SET category = 'UNKNOWN', category_display_name = 'Unknown', "
                + "category_group = 'OTHER' WHERE id = ?", code);
        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_fold_decision"));
        jdbcTemplate.update("UPDATE changes SET category = 'FEATURE', category_display_name = 'Feature', "
                + "category_group = 'FEATURE' WHERE id = ?", code);

        LINEAR.respondWithIdentifiedIssue("OPS-7", "Rotate S3 credentials", "Done", "completed", TEAM, WORKSPACE);
        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(1))
                .andExpect(jsonPath("$.changes[0].security").value(true))
                .andExpect(jsonPath("$.decisions[0].changeId").value(code.toString()))
                .andExpect(jsonPath("$.decisions[0].action").value("EDIT"))
                .andExpect(jsonPath("$.decisions[0].reviewerName").value("Member"))
                .andExpect(jsonPath("$.decisions[0].foldedChangeId").value(tracker.toString()))
                .andExpect(jsonPath("$.foldDecisions[0].addsSecurity").value(true))
                .andExpect(jsonPath("$.linkedIssueRead").value("PENDING"));
        assertThat(jdbcTemplate.queryForObject("SELECT reviewer_name FROM changes WHERE id = ?", String.class, code))
                .as("a recorded human review of the code change").isEqualTo("Member");

        // Only the issue the fold added is read: the others were read at this review already.
        LINEAR.clearRequests();
        drainReads();
        assertThat(LINEAR.requests()).hasSize(1);
        assertThat(JIRA.issueRequests()).isEmpty();
        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.linkedIssueRead").value("SUCCEEDED"))
                .andExpect(jsonPath("$.linkedIssues[0].key").value("OPS-7"))
                .andExpect(jsonPath("$.linkedIssues[0].statusAtReview").value("Done"))
                .andExpect(jsonPath("$.linkedIssues[0].open").value(false));
        mockMvc.perform(get(release.substring("/api".length())).session(workspace.member()))
                .andExpect(content().string(containsString("Marked security when OPS-7 was folded in.")));
        // ADR-0048: the fold's review is kept, naming the release and the folded change.
        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.changes[0].reviews.length()").value(1))
                .andExpect(jsonPath("$.changes[0].reviews[0].origin").value("RELEASE_FOLD"))
                .andExpect(jsonPath("$.changes[0].reviews[0].releaseVersion").value("0.2.0"))
                .andExpect(jsonPath("$.changes[0].reviews[0].foldedChangeId").value(tracker.toString()))
                .andExpect(jsonPath("$.changes[0].reviews[0].decision").doesNotExist())
                .andExpect(jsonPath("$.changes[0].reviews[0].note").doesNotExist())
                .andExpect(jsonPath("$.changes[0].reviews[0].reviewerName").value("Member"))
                .andExpect(jsonPath("$.changes[0].reviews[0].security").value(true))
                .andExpect(jsonPath("$.changes[0].reviews[0].corrected").value(true));
        mockMvc.perform(get(release.substring("/api".length())).session(workspace.member()))
                .andExpect(content().string(containsString("folding OPS-7 into it in release 0.2.0")));

        send(workspace.admin(), post(release + "/approve"), null).andExpect(status().isOk());
        assertThat(note(release))
                .contains("## 🔒 Security\n\n- rotate S3 credentials used by integration tests [OPS-7] (Done)\n");
    }

    @Test
    void aDismissedSuggestionIsNotOfferedAgainAndNothingIsFolded() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 61, "feat: sign-in throttling", """
                [{"key":"APP-48","title":"Throttle sign-ins","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-48","tracker":"JIRA","statusCategory":"done"}]""");
        UUID tracker = tracker(workspace, "JIRA", "APP-48", "APP-48: Throttle sign-ins",
                "https://acme.atlassian.net/browse/APP-48");
        String release = draft(workspace, "1.2.0", code, tracker);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());

        mockMvc.perform(post(release.substring("/api".length()) + "/folding-suggestions/" + tracker + "/decision")
                        .session(workspace.admin()).with(csrf())
                        .param("codeChangeId", code.toString())
                        .param("decision", "DISMISS"))
                .andExpect(redirectedUrl(release.substring("/api".length())));
        send(workspace.admin(), get(release), null)
                .andExpect(jsonPath("$.changes.length()").value(2))
                .andExpect(jsonPath("$.foldingSuggestions.length()").value(0))
                .andExpect(jsonPath("$.foldDecisions[0].decision").value("DISMISSED"))
                .andExpect(jsonPath("$.foldDecisions[0].removal").doesNotExist());
        mockMvc.perform(get(release.substring("/api".length())).session(workspace.admin()))
                .andExpect(content().string(not(containsString("id=\"folding-suggestions\""))));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_fold_decisions", Integer.class)).isEqualTo(1);
    }

    // #119: the review-time read and an acceptance meet inside their transactions. Each test
    // holds one of them just after it loaded the release's linked issues, lets the other one
    // run, and checks that the other waits for the release's lock rather than racing it.

    @Test
    void anAcceptanceMadeWhileTheReadIsBeingRecordedWaitsForItAndBothAreKept() throws Exception {
        Workspace workspace = workspace();
        String release = inReviewWithOpenIssue(workspace);
        // The worker loads the rows once to choose what to read and again to record it.
        Pause pause = holdRowsLoaded(2);

        CompletableFuture<Boolean> read = pause.start(() -> readWorker.processOne());
        pause.awaitHeld();
        CompletableFuture<Integer> acceptance = alongside(() -> accept(workspace.member(), release, "In Progress"));
        boolean waited = stillRunning(acceptance);
        pause.release();

        assertThat(read.get(15, TimeUnit.SECONDS)).isTrue();
        assertThat(acceptance.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(row()).containsEntry("status", "In Progress")
                .containsEntry("accepted_status", "In Progress")
                .containsEntry("accepter_name", "Member");
        assertThat(row().get("read_at")).isNotNull();
        assertThat(waited).as("the other side waited for the release's lock").isTrue();
    }

    @Test
    void aReadRecordedWhileAnAcceptanceIsBeingMadeWaitsForItAndBothAreKept() throws Exception {
        Workspace workspace = workspace();
        String release = inReviewWithOpenIssue(workspace);
        Pause pause = holdRowLookedUp(1);

        CompletableFuture<Integer> acceptance = pause.start(() -> accept(workspace.member(), release, "In Progress"));
        pause.awaitHeld();
        CompletableFuture<Boolean> read = alongside(() -> readWorker.processOne());
        boolean waited = stillRunning(read);
        pause.release();

        assertThat(acceptance.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(read.get(15, TimeUnit.SECONDS)).isTrue();
        assertThat(row()).containsEntry("status", "In Progress")
                .containsEntry("accepted_status", "In Progress")
                .containsEntry("accepter_name", "Member");
        assertThat(row().get("read_at")).isNotNull();
        assertThat(waited).as("the other side waited for the release's lock").isTrue();
    }

    // #122: a fold is a write to the release, so it takes the release's lock before anything else.
    @Test
    void aChosenFoldMadeWhileTheReadIsBeingRecordedWaitsForTheReleasesLock() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 27, "docs: S3 storage guide", null);
        UUID tracker = tracker(workspace, "JIRA", "APP-19", "APP-19: Document S3 storage",
                "https://acme.atlassian.net/browse/APP-19");
        String release = inReviewWithOpenIssueAnd(workspace, code, tracker);
        Pause pause = holdRowsLoaded(2);

        CompletableFuture<Boolean> read = pause.start(() -> readWorker.processOne());
        pause.awaitHeld();
        CompletableFuture<Integer> fold = alongside(() -> send(workspace.member(), post(release + "/folds"),
                Map.of("trackerChangeId", tracker.toString(), "codeChangeId", code.toString(), "removal", "REJECT",
                        "reason", REASON)).andReturn().getResponse().getStatus());
        boolean waited = stillRunning(fold);
        pause.release();

        assertThat(read.get(15, TimeUnit.SECONDS)).isTrue();
        assertThat(fold.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(jdbcTemplate.queryForObject("SELECT evidence FROM release_fold_decisions", String.class))
                .isEqualTo("CHOSEN");
        assertThat(waited).as("the fold waited for the release's lock").isTrue();
    }

    // ADR-0048: a fold reads its two changes' flags only under their locks. An Inbox review of the
    // code change that commits after the fold read the release, and before it locked the changes,
    // is what the fold builds on: never overwritten with what the fold read first.
    @Test
    void aFoldCarriesOverTheReviewThatCommittedBeforeItLockedTheChanges() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 30, "ci: rotate S3 credentials used by integration tests", null);
        UUID tracker = tracker(workspace, "LINEAR", "OPS-7", "Rotate S3 credentials",
                "https://linear.app/acme/issue/OPS-7/rotate-s3-credentials");
        jdbcTemplate.update("UPDATE changes SET security = true WHERE id = ?", tracker);
        String release = draft(workspace, "0.2.0", code, tracker);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        // A chosen fold looks the pair up after it read the release's changes, and before it locks them.
        Pause pause = holdFoldPairLookedUp(1);

        CompletableFuture<Integer> fold = pause.start(() -> send(workspace.member(), post(release + "/folds"),
                Map.of("trackerChangeId", tracker.toString(), "codeChangeId", code.toString(), "removal", "REJECT",
                        "reason", REASON)).andReturn().getResponse().getStatus());
        pause.awaitHeld();
        send(workspace.admin(), post("/api/projects/" + workspace.projectId() + "/changes/" + code + "/review"),
                Map.of("category", "fix", "breaking", true)).andExpect(status().isOk());
        pause.release();

        assertThat(fold.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(jdbcTemplate.queryForMap("SELECT category, breaking, security, reviewer_name FROM changes WHERE id = ?", code))
                .as("the Inbox review's category and breaking flag, and the tracker change's security flag")
                .containsEntry("category", "FIX").containsEntry("breaking", true).containsEntry("security", true)
                .containsEntry("reviewer_name", "Member");
        assertThat(jdbcTemplate.queryForList("""
                SELECT origin, category, breaking, security, corrected, reviewer_name FROM change_reviews
                WHERE change_id = ? ORDER BY reviewed_at
                """, code))
                .extracting(row -> List.of(row.get("origin"), row.get("category"), row.get("breaking"), row.get("security"),
                        row.get("corrected"), row.get("reviewer_name")))
                .containsExactly(
                        List.of("INBOX", "FIX", true, false, true, "Owner"),
                        // Corrected: it adds the security flag to what the Inbox review left.
                        List.<Object>of("RELEASE_FOLD", "FIX", true, true, true, "Member"));
        assertThat(jdbcTemplate.queryForMap("SELECT adds_breaking, adds_security FROM release_fold_decisions"))
                .containsEntry("adds_breaking", false).containsEntry("adds_security", true);
    }

    @Test
    void aSuggestionAcceptedWhileTheReadIsBeingRecordedWaitsForTheReleasesLock() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 21, "feat(schedule): Quartz backup schedules", """
                [{"key":"APP-12","title":"Quartz schedules","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-12","tracker":"JIRA","statusCategory":"done"}]""");
        UUID tracker = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        String release = inReviewWithOpenIssueAnd(workspace, code, tracker);
        JIRA.respondWithIssue("APP-12", "Quartz schedules", "Story", "Done", "");
        Pause pause = holdRowsLoaded(2);

        CompletableFuture<Boolean> read = pause.start(() -> readWorker.processOne());
        pause.awaitHeld();
        CompletableFuture<Integer> fold = alongside(() -> send(workspace.member(),
                put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                .andReturn().getResponse().getStatus());
        boolean waited = stillRunning(fold);
        pause.release();

        assertThat(read.get(15, TimeUnit.SECONDS)).isTrue();
        assertThat(fold.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(waited).as("the decision waited for the release's lock").isTrue();
    }

    @Test
    void aReadRecordedOverAnExistingRowNeverWritesBackTheAcceptanceItLoaded() throws Exception {
        Workspace workspace = workspace();
        String release = inReviewWithOpenIssue(workspace);
        drainReads();
        assertThat(accept(workspace.member(), release, "In Progress")).isEqualTo(200);
        // A second review keeps the row and its acceptance, and reads the issue again.
        send(workspace.admin(), post(release + "/return-to-draft"), null).andExpect(status().isOk());
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        dueNow();
        Pause pause = holdRowsLoaded(2);

        CompletableFuture<Boolean> read = pause.start(() -> readWorker.processOne());
        pause.awaitHeld();
        // The worker holds the row as it was, accepted by Member; the owner accepts it again.
        CompletableFuture<Integer> acceptance = alongside(() -> accept(workspace.admin(), release, "In Progress"));
        boolean waited = stillRunning(acceptance);
        pause.release();

        assertThat(read.get(15, TimeUnit.SECONDS)).isTrue();
        assertThat(acceptance.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        assertThat(row()).containsEntry("status", "In Progress").containsEntry("accepter_name", "Owner");
        assertThat(waited).as("the other side waited for the release's lock").isTrue();
    }

    @Test
    void reviewRequestedAgainWhileAReadIsBeingRecordedNeitherLosesTheAcceptanceNorKeepsTheOldRead() throws Exception {
        Workspace workspace = workspace();
        String release = inReviewWithOpenIssue(workspace);
        drainReads();
        assertThat(accept(workspace.member(), release, "In Progress")).isEqualTo(200);
        send(workspace.admin(), post(release + "/return-to-draft"), null).andExpect(status().isOk());
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        dueNow();
        Pause pause = holdRowsLoaded(2);

        // The read of the second review is held while it records; the release goes back to
        // draft and is sent for review a third time meanwhile.
        CompletableFuture<Boolean> read = pause.start(() -> readWorker.processOne());
        pause.awaitHeld();
        CompletableFuture<Integer> again = alongside(() -> {
            send(workspace.admin(), post(release + "/return-to-draft"), null).andExpect(status().isOk());
            return send(workspace.admin(), post(release + "/request-review"), null).andReturn().getResponse().getStatus();
        });
        boolean waited = stillRunning(again);
        pause.release();

        assertThat(read.get(15, TimeUnit.SECONDS)).isTrue();
        assertThat(again.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        // The third review starts from nothing read, keeps the acceptance, and is read again.
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM linked_issue_reads", String.class)).isEqualTo("PENDING");
        assertThat(row()).containsEntry("status", null).containsEntry("accepter_name", "Member");
        JIRA.respondWithIssue("APP-53", "Retention preview", "Story", "In Review", "");
        drainReads();
        assertThat(row()).containsEntry("status", "In Review").containsEntry("accepter_name", "Member");
        assertThat(waited).as("the other side waited for the release's lock").isTrue();
    }

    private String inReviewWithOpenIssue(Workspace workspace) throws Exception {
        UUID change = code(workspace, 1, "feat: preview a retention policy", """
                [{"key":"APP-53","title":"Retention preview","type":"Story","status":"In Progress","url":"https://acme.atlassian.net/browse/APP-53","tracker":"JIRA","statusCategory":"open"}]""");
        String release = draft(workspace, "1.0.0", change);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        JIRA.respondWithIssue("APP-53", "Retention preview", "Story", "In Progress", "");
        dueNow();
        return release;
    }

    // A release in review with an open issue to read, and these changes besides.
    private String inReviewWithOpenIssueAnd(Workspace workspace, UUID... changes) throws Exception {
        UUID change = code(workspace, 1, "feat: preview a retention policy", """
                [{"key":"APP-53","title":"Retention preview","type":"Story","status":"In Progress","url":"https://acme.atlassian.net/browse/APP-53","tracker":"JIRA","statusCategory":"open"}]""");
        UUID[] all = new UUID[changes.length + 1];
        all[0] = change;
        System.arraycopy(changes, 0, all, 1, changes.length);
        String release = draft(workspace, "1.0.0", all);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        JIRA.respondWithIssue("APP-53", "Retention preview", "Story", "In Progress", "");
        dueNow();
        return release;
    }

    private int accept(MockHttpSession session, String release, String shownStatus) {
        try {
            return send(session, post(release + "/linked-issues/acceptance"),
                    Map.of("tracker", "JIRA", "key", "APP-53", "status", shownStatus))
                    .andReturn().getResponse().getStatus();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Map<String, Object> row() {
        return jdbcTemplate.queryForMap("SELECT status, read_at, accepted_status, accepter_name FROM release_linked_issues");
    }

    private void dueNow() {
        jdbcTemplate.update("UPDATE linked_issue_reads SET next_attempt_at = now() - interval '1 second' WHERE status = 'PENDING'");
    }

    // Whether the other side is still running half a second later: waiting for the release's
    // lock. Checked last, so that without the lock a test reports what the race did first.
    private static boolean stillRunning(CompletableFuture<?> other) throws InterruptedException {
        Thread.sleep(500);
        return !other.isDone();
    }

    private final ExecutorService threads = Executors.newCachedThreadPool();

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    private <T> CompletableFuture<T> alongside(ThrowingSupplier<T> work) {
        return CompletableFuture.supplyAsync(work.unchecked(), threads);
    }

    // Holds the thread a Pause started inside its n-th load of a release's linked issues.
    @SuppressWarnings("unchecked")
    private Pause holdRowsLoaded(int onCall) {
        Pause pause = new Pause(onCall);
        Answer<Object> real = (Answer<Object>) Mockito.mockingDetails(linkedIssueRows).getMockCreationSettings().getDefaultAnswer();
        Mockito.doAnswer(invocation -> pause.after(real.answer(invocation)))
                .when(linkedIssueRows).findAllByReleaseIdAndOrganizationId(any(), any());
        return pause;
    }

    // Holds the thread a Pause started inside its n-th look-up of a fold's pair.
    @SuppressWarnings("unchecked")
    private Pause holdFoldPairLookedUp(int onCall) {
        Pause pause = new Pause(onCall);
        Answer<Object> real = (Answer<Object>) Mockito.mockingDetails(foldRows).getMockCreationSettings().getDefaultAnswer();
        Mockito.doAnswer(invocation -> pause.after(real.answer(invocation))).when(foldRows).findById(any());
        return pause;
    }

    // Holds the thread a Pause started inside its n-th lookup of one linked issue.
    @SuppressWarnings("unchecked")
    private Pause holdRowLookedUp(int onCall) {
        Pause pause = new Pause(onCall);
        Answer<Object> real = (Answer<Object>) Mockito.mockingDetails(linkedIssueRows).getMockCreationSettings().getDefaultAnswer();
        Mockito.doAnswer(invocation -> pause.after(real.answer(invocation))).when(linkedIssueRows).findById(any());
        return pause;
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;

        default Supplier<T> unchecked() {
            return () -> {
                try {
                    return get();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            };
        }
    }

    /** One thread, held after its n-th call returned, until the test lets it go. */
    private final class Pause {

        private final int onCall;
        private final AtomicInteger calls = new AtomicInteger();
        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private volatile Thread thread;

        private Pause(int onCall) {
            this.onCall = onCall;
        }

        <T> CompletableFuture<T> start(ThrowingSupplier<T> work) {
            return CompletableFuture.supplyAsync(() -> {
                thread = Thread.currentThread();
                return work.unchecked().get();
            }, threads);
        }

        Object after(Object result) throws InterruptedException {
            if (Thread.currentThread() == thread && calls.incrementAndGet() == onCall) {
                held.countDown();
                assertThat(released.await(15, TimeUnit.SECONDS)).as("released by the test").isTrue();
            }
            return result;
        }

        void awaitHeld() throws InterruptedException {
            assertThat(held.await(15, TimeUnit.SECONDS)).as("reached the call it is held in").isTrue();
        }

        void release() {
            released.countDown();
        }
    }

    private void confirmDuplicate(Workspace workspace, UUID change, UUID duplicateOf) {
        jdbcTemplate.update("""
                INSERT INTO duplicate_candidates (id, organization_id, project_id, change_id, duplicate_of_id, similarity,
                    evidence, status, decided_by, decider_name, created_at, decided_at)
                VALUES (?, ?, ?, ?, ?, 0.95, '{"title":0.9,"content":0.9,"paths":0}'::jsonb, 'CONFIRMED',
                    (SELECT id FROM app_users WHERE role = 'ADMIN'), 'Owner', now(), now())
                """, UUID.randomUUID(), workspace.organizationId(), workspace.projectId(), change, duplicateOf);
    }

    private void drainReads() {
        do {
            jdbcTemplate.update("UPDATE linked_issue_reads SET next_attempt_at = now() - interval '1 second' WHERE status = 'PENDING'");
        } while (readWorker.processOne());
    }

    private void approveAll(Workspace workspace, String release, UUID... changes) throws Exception {
        for (UUID change : changes) {
            send(workspace.admin(), put(release + "/changes/" + change + "/decision"),
                    Map.of("action", "APPROVE", "category", "FEATURE", "breaking", false, "security", false))
                    .andExpect(status().isOk());
        }
        send(workspace.admin(), post(release + "/approve"), null).andExpect(status().isOk());
    }

    // The note of the audience that prints linked issues.
    private String note(String release) {
        return jdbcTemplate.queryForObject("""
                SELECT n.content FROM release_audience_notes n JOIN audience_definitions a ON a.id = n.audience_id
                WHERE a.code = 'tracking' AND n.release_id = ?
                """, String.class, UUID.fromString(release.substring(release.lastIndexOf('/') + 1)));
    }

    private String draft(Workspace workspace, String version, UUID... changes) throws Exception {
        String created = send(workspace.admin(), post("/api/projects/" + workspace.projectId() + "/releases"),
                Map.of("version", version)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String release = "/api/projects/" + workspace.projectId() + "/releases/" + JsonPath.read(created, "$.id");
        send(workspace.admin(), post(release + "/changes"), Map.of("changeIds", List.of(changes))).andExpect(status().isOk());
        return release;
    }

    private UUID code(Workspace workspace, int number, String title, String linkedIssues) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO changes
                    (id, organization_id, project_id, source_id, source_type, external_id, origin, pull_request_number,
                     title, author_login, labels, target_branch, merge_commit_sha, merged_at, url, received_at,
                     category, category_display_name, category_group, breaking, needs_review, classification_reasons,
                     classification_source, ai_status, processing_status, changed_file_status, review_triggers,
                     linked_context_status, linked_issues)
                VALUES (?, ?, ?, ?, 'GITHUB', ?, 'IMPORT', ?, ?, 'mai-dev', '{}', 'main', ?, now(), ?, now(),
                        'FEATURE', 'Feature', 'FEATURE', false, true, '{}', 'RULES', 'NOT_REQUESTED', 'COMPLETED',
                        'UNAVAILABLE', '[]', ?, ?::jsonb)
                """, id, workspace.organizationId(), workspace.projectId(), workspace.github(), "#" + number, number, title,
                "%040d".formatted(number), "https://github.com/acme/app/pull/" + number,
                linkedIssues == null ? "NOT_FOUND" : "COLLECTED", linkedIssues);
        return id;
    }

    private UUID tracker(Workspace workspace, String type, String key, String title, String url) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO changes
                    (id, organization_id, project_id, source_id, source_type, external_id, origin, pull_request_number,
                     title, labels, merged_at, url, received_at, category, category_display_name, category_group,
                     breaking, needs_review, classification_reasons, classification_source, ai_status, processing_status,
                     changed_file_status, review_triggers, linked_context_status)
                VALUES (?, ?, ?, ?, ?, ?, 'IMPORT', ?, ?, '{}', now(), ?, now(), 'FEATURE', 'Feature', 'FEATURE', false,
                        true, '{}', 'RULES', 'NOT_REQUESTED', 'COMPLETED', 'NOT_SUPPORTED', '[]', 'NOT_SUPPORTED')
                """, id, workspace.organizationId(), workspace.projectId(),
                type.equals("JIRA") ? workspace.jira() : workspace.linear(), type, key, "LINEAR".equals(type) ? 7 : Integer.parseInt(key.substring(key.indexOf('-') + 1)),
                title, url);
        return id;
    }

    // An Organization with a GitHub, a Jira, and a Linear source, and an audience that prints linked issues.
    private Workspace workspace() throws Exception {
        RegistrationRequest registration = new RegistrationRequest();
        registration.setOrganizationName("Acme");
        registration.setDisplayName("Owner");
        registration.setEmail("owner@acme.test");
        registration.setPassword("owner-password");
        UUID organizationId = registrationService.register(registration).organizationId();
        MockHttpSession admin = login("owner@acme.test", "owner-password");
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at)
                VALUES (?, ?, 'member@acme.test', ?, 'Member', 'MEMBER', now())
                """, UUID.randomUUID(), organizationId, passwordEncoder.encode("member-password"));
        MockHttpSession member = login("member@acme.test", "member-password");

        UUID projectId = UUID.fromString(JsonPath.read(send(admin, post("/api/projects"), Map.of("name", "App"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        String sources = "/api/projects/" + projectId + "/sources";
        UUID github = id(send(admin, post(sources), Map.of("type", "GITHUB", "owner", "acme", "repository", "app")));
        UUID jira = id(send(admin, post(sources), Map.of("type", "JIRA", "siteUrl", JiraStub.SITE, "projectKey", "APP",
                "accountEmail", "bot@acme.test", "apiToken", "jira-review-token")));
        LINEAR.respondWithTeam(TEAM, WORKSPACE, "OPS");
        UUID linear = id(send(admin, post(sources), Map.of("type", "LINEAR", "teamId", TEAM,
                "webhookSecret", "lin_wh_review-test", "apiToken", "lin_api_review-test")));
        send(admin, post("/api/audiences"), Map.of("code", "tracking", "displayName", "Tracking",
                "communicationIntent", "", "templateBody", TEMPLATE)).andExpect(status().isCreated());
        JIRA.reset();
        LINEAR.reset();
        return new Workspace(organizationId, projectId, github, jira, linear, admin, member);
    }

    private static UUID id(ResultActions created) throws Exception {
        return UUID.fromString(JsonPath.read(created.andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString(), "$.id"));
    }

    private ResultActions send(MockHttpSession session, MockHttpServletRequestBuilder request, Object body) throws Exception {
        request.session(session).with(csrf());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(new tools.jackson.databind.ObjectMapper().writeValueAsString(body));
        }
        return mockMvc.perform(request);
    }

    private MockHttpSession login(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/login").with(csrf()).param("email", email).param("password", password))
                .andExpect(status().isFound())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private record Workspace(UUID organizationId, UUID projectId, UUID github, UUID jira, UUID linear,
                             MockHttpSession admin, MockHttpSession member) {
    }
}
