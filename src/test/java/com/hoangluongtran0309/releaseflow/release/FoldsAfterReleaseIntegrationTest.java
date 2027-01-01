package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.change.ChangeExclusionRequest;
import com.hoangluongtran0309.releaseflow.change.ChangeExclusionService;
import com.hoangluongtran0309.releaseflow.configuration.UiNotice;
import com.hoangluongtran0309.releaseflow.support.JiraStub;
import com.hoangluongtran0309.releaseflow.support.LinearStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ADR-0041, amended 2026-11-30 (#110, #74), one test per point: a reject in a fold takes a
 * reason (1), a tracker change whose work shipped is marked (2), Add all available leaves it out
 * and names it (3), an Inbox card says where its change went (4), and a reviewer folds a tracker
 * change into a code change they choose (5).
 */
class FoldsAfterReleaseIntegrationTest extends PostgreSqlIntegrationTest {

    private static final JiraStub JIRA = JiraStub.start();
    private static final LinearStub LINEAR = LinearStub.start();
    private static final String TEAM = "11111111-1111-4111-8111-111111111111";
    private static final String WORKSPACE = "22222222-2222-4222-8222-222222222222";
    private static final String REASON = "APP-12 is tracked by #21, which carries the release-note entry.";
    private static final String APP_12 = """
            [{"key":"APP-12","title":"Quartz schedules","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-12","tracker":"JIRA","statusCategory":"done"}]""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ChangeExclusionService exclusionService;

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
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, "
                + "automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, "
                + "automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, "
                + "release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM duplicate_candidates");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM integration_sources");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    // Point 1.
    @Test
    void aRejectInAFoldTakesAReasonAndTheSuggestionSaysWhatEachRemovalLeaves() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12);
        UUID tracker = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        String release = inReview(workspace, "0.2.0", code, tracker);
        String page = release.substring("/api".length());

        // A member rejects only, and reads what the reject leaves.
        mockMvc.perform(get(page).session(workspace.member()))
                .andExpect(content().string(containsString(
                        "Reject keeps APP-12 available to later releases, which mark it as shipped with #21.")))
                .andExpect(content().string(not(containsString("Exclude means no release offers APP-12 again."))))
                .andExpect(content().string(not(containsString("Fold, and exclude APP-12 from releases"))));
        // An administrator reads both, and the exclude is the primary button, before the reject.
        String admin = mockMvc.perform(get(page).session(workspace.admin()))
                .andReturn().getResponse().getContentAsString();
        assertThat(admin).contains("Exclude means no release offers APP-12 again.", "Why APP-12 leaves this release");
        int exclude = admin.indexOf("value=\"EXCLUDE\" class=\"btn btn-primary btn-sm\"");
        int reject = admin.indexOf("value=\"REJECT\" class=\"btn btn-sm btn-outline\"");
        assertThat(exclude).isPositive();
        assertThat(reject).isGreaterThan(exclude);

        for (Map<String, String> missing : List.of(
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", "  "))) {
            send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"), missing)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("invalid_fold_decision"))
                    .andExpect(jsonPath("$.detail").value(
                            "Say why the tracker change leaves this release. The reason is kept with the fold."));
        }
        // The page keeps the reason field and says what is missing on it.
        mockMvc.perform(post(page + "/folding-suggestions/" + tracker + "/decision").session(workspace.member()).with(csrf())
                        .param("codeChangeId", code.toString()).param("decision", "ACCEPT").param("removal", "REJECT")
                        .param("reason", ""))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("id=\"fold-" + tracker + "-reason-error\"")));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_fold_decisions", Integer.class)).isZero();

        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.foldDecisions[0].removal").value("REJECTED"))
                .andExpect(jsonPath("$.foldDecisions[0].reason").value(REASON));
        assertThat(jdbcTemplate.queryForObject("SELECT reason FROM release_fold_decisions", String.class)).isEqualTo(REASON);
        mockMvc.perform(get(page).session(workspace.member()))
                .andExpect(content().string(containsString("APP-12 was folded in by Member: " + REASON)));
    }

    // Point 2.
    @Test
    void aTrackerChangeWhoseWorkShippedIsMarkedWithTheCodeChangeAndReleaseThatCarriedIt() throws Exception {
        Workspace workspace = workspace();
        UUID keyed = code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12);
        UUID duplicated = code(workspace, 30, "ci: rotate S3 credentials used by integration tests", null);
        UUID shippedRelease = published(workspace, "0.1.0", keyed, duplicated);
        UUID story = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules", "https://acme.atlassian.net/browse/APP-12");
        UUID task = tracker(workspace, "LINEAR", "OPS-7", "Rotate S3 credentials",
                "https://linear.app/acme/issue/OPS-7/rotate-s3-credentials");
        confirmDuplicate(workspace, task, duplicated);
        // Its code change is only available, not published: no mark.
        code(workspace, 22, "feat(restore): restore preview", """
                [{"key":"APP-13","title":"Restore preview","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-13","tracker":"JIRA","statusCategory":"done"}]""");
        UUID open = tracker(workspace, "JIRA", "APP-13", "APP-13: Restore preview", "https://acme.atlassian.net/browse/APP-13");

        String release = draft(workspace, "0.2.0", task);
        String available = send(workspace.member(), get(release + "/available-changes"), null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Map<String, Object>>>read(available, "$[?(@.id == '" + story + "')].shippedWith[*]"))
                .containsExactly(Map.of("changeId", keyed.toString(), "reference", "#21",
                        "releaseId", shippedRelease.toString(), "version", "0.1.0"));
        assertThat(JsonPath.<List<Object>>read(available, "$[?(@.id == '" + open + "')].shippedWith[*]")).isEmpty();
        // The confirmed duplicate counts too, on the change the release holds.
        send(workspace.member(), get(release), null)
                .andExpect(jsonPath("$.changes[0].shippedWith[0].reference").value("#30"))
                .andExpect(jsonPath("$.changes[0].shippedWith[0].version").value("0.1.0"));
        send(workspace.member(), get("/api/projects/" + workspace.projectId() + "/changes"), null)
                .andExpect(jsonPath("$[?(@.id == '" + story + "')].shippedWith[0].changeId").value(keyed.toString()));

        String page = release.substring("/api".length());
        mockMvc.perform(get(page).session(workspace.member()))
                .andExpect(content().string(containsString("id=\"available-shipped-" + story + "\"")))
                .andExpect(content().string(containsString("APP-12: its work shipped in 0.1.0 with #21.")))
                .andExpect(content().string(containsString("id=\"included-shipped-" + task + "\"")))
                .andExpect(content().string(containsString("OPS-7: its work shipped in 0.1.0 with #30.")))
                .andExpect(content().string(not(containsString("id=\"available-shipped-" + open + "\""))))
                .andExpect(content().string(not(containsString("Exclude: already shipped"))));

        // An administrator excludes it from the release page, with the prefilled reason.
        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(containsString("id=\"exclude-shipped-" + story + "\"")))
                .andExpect(content().string(containsString(
                        "APP-12 shipped with #21 in 0.1.0, which carries its release-note entry.")));
        mockMvc.perform(post(page + "/changes/" + story + "/exclusion").session(workspace.member()).with(csrf())
                        .param("reason", "Shipped."))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(page + "/changes/" + story + "/exclusion").session(workspace.admin()).with(csrf())
                        .param("reason", ""))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(page + "/changes/" + story + "/exclusion").session(workspace.admin()).with(csrf())
                        .param("reason", "APP-12 shipped with #21 in 0.1.0, which carries its release-note entry."))
                .andExpect(redirectedUrl(page + "#available-changes"));
        assertThat(jdbcTemplate.queryForObject("SELECT exclusion_reason FROM changes WHERE id = ?", String.class, story))
                .isEqualTo("APP-12 shipped with #21 in 0.1.0, which carries its release-note entry.");
    }

    // Point 3.
    @Test
    void addAllAvailableLeavesOutAStoryWhoseWorkShippedAndNamesIt() throws Exception {
        Workspace workspace = workspace();
        UUID first = code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12);
        String app14 = """
                [{"key":"APP-14","title":"Retention","type":"Story","status":"Done","url":"https://acme.atlassian.net/browse/APP-14","tracker":"JIRA","statusCategory":"done"}]""";
        UUID partOne = code(workspace, 22, "feat(retention): add retention policies", app14);
        published(workspace, "0.1.0", first, partOne);
        UUID story = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules", "https://acme.atlassian.net/browse/APP-12");
        // Its second pull request is available too, so it is added, and its suggestion is offered.
        UUID partTwo = code(workspace, 23, "feat(retention): preview a policy", app14);
        UUID second = tracker(workspace, "JIRA", "APP-14", "APP-14: Retention", "https://acme.atlassian.net/browse/APP-14");
        UUID unrelated = tracker(workspace, "JIRA", "APP-15", "APP-15: Unrelated", "https://acme.atlassian.net/browse/APP-15");

        String release = created(workspace, "0.2.0");
        String page = release.substring("/api".length());
        MvcResult added = mockMvc.perform(post(page + "/changes").session(workspace.admin()).with(csrf())
                        .param("allAvailable", "true"))
                .andExpect(redirectedUrl(page))
                .andExpect(flash().attribute(UiNotice.FLASH_ATTRIBUTE, new UiNotice(UiNotice.Severity.INFO,
                        "ui.release.leftOutShipped", List.of(1, "APP-12 (#21, 0.1.0)"))))
                .andReturn();
        mockMvc.perform(get(page).session(workspace.admin()).flashAttrs(added.getFlashMap()))
                .andExpect(content().string(containsString(
                        "Left out 1 tracker change whose work already shipped: APP-12 (#21, 0.1.0). They stay in Available changes.")));
        String view = send(workspace.admin(), get(release), null).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(view, "$.changes[*].id"))
                .containsExactlyInAnyOrder(partTwo.toString(), second.toString(), unrelated.toString());
        send(workspace.admin(), get(release + "/available-changes"), null)
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(story.toString()));

        // The API leaves it out the same way, and an explicit list adds exactly what it names.
        jdbcTemplate.update("DELETE FROM release_changes WHERE release_id = ?",
                UUID.fromString(release.substring(release.lastIndexOf('/') + 1)));
        send(workspace.admin(), post(release + "/changes"), Map.of("allAvailable", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(3));
        send(workspace.admin(), post(release + "/changes"), Map.of("changeIds", List.of(story)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(4))
                .andExpect(jsonPath("$.changes[?(@.id == '" + story + "')].shippedWith[0].reference").value("#21"));
        send(workspace.admin(), post(release + "/request-review"), null)
                .andExpect(jsonPath("$.foldingSuggestions[?(@.trackerReference == 'APP-14')].codeReference").value("#23"));
    }

    // Point 4.
    @Test
    void anInboxCardNamesItsReleaseAndEachFoldThatTookItOut() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12);
        UUID tracker = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        String release = inReview(workspace, "0.2.0", code, tracker);
        UUID releaseId = UUID.fromString(release.substring(release.lastIndexOf('/') + 1));
        send(workspace.member(), put(release + "/folding-suggestions/" + tracker + "/decision"),
                Map.of("codeChangeId", code.toString(), "decision", "ACCEPT", "removal", "REJECT", "reason", REASON))
                .andExpect(status().isOk());

        String changes = send(workspace.member(), get("/api/projects/" + workspace.projectId() + "/changes"), null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Object>>read(changes, "$[?(@.id == '" + code + "')].release.version")).containsExactly("0.2.0");
        assertThat(JsonPath.<List<Object>>read(changes, "$[?(@.id == '" + code + "')].release.status")).containsExactly("IN_REVIEW");
        assertThat(JsonPath.<List<Object>>read(changes, "$[?(@.id == '" + tracker + "')].release")).containsExactly((Object) null);
        List<Map<String, Object>> folds = JsonPath.read(changes, "$[?(@.id == '" + tracker + "')].folds[*]");
        assertThat(folds).singleElement().satisfies(fold -> assertThat(fold)
                .containsEntry("releaseId", releaseId.toString()).containsEntry("version", "0.2.0")
                .containsEntry("codeChangeId", code.toString()).containsEntry("codeReference", "#21")
                .containsEntry("removal", "REJECTED").containsEntry("reason", REASON)
                .containsEntry("deciderName", "Member"));

        String inbox = mockMvc.perform(get("/changes").param("project", workspace.projectId().toString())
                        .session(workspace.member()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(inbox).contains("id=\"in-release-" + code + "\"", "In 0.2.0 (In review)",
                "id=\"folded-out-" + tracker + "-" + releaseId + "\"",
                "Folded into #21 in 0.2.0 and rejected from it, so it stays available, by", REASON);
        mockMvc.perform(get("/changes").param("project", workspace.projectId().toString()).param("lang", "vi")
                        .session(workspace.member()))
                .andExpect(content().string(containsString("Trong 0.2.0 (")))
                .andExpect(content().string(containsString("Đã gộp vào #21 trong 0.2.0 và bị từ chối khỏi release đó")));

        // A reject recorded before V43 has no reason, and the card says so rather than invent one.
        UUID earlier = UUID.fromString(JsonPath.read(send(workspace.admin(), post("/api/projects/" + workspace.projectId()
                + "/releases"), Map.of("version", "0.1.0")).andReturn().getResponse().getContentAsString(), "$.id"));
        recordedBeforeV43(earlier, tracker, code, workspace);
        mockMvc.perform(get("/changes").param("project", workspace.projectId().toString()).session(workspace.member()))
                .andExpect(content().string(containsString("id=\"folded-out-" + tracker + "-" + earlier + "\"")))
                .andExpect(content().string(containsString("no reason recorded")));

        // Excluded since: the card says what the exclusion does, not that the story stays available.
        exclusionService.exclude(principal(workspace.admin()), workspace.projectId(), tracker,
                exclusion("APP-12 shipped with #21, which carries its release-note entry."));
        String excluded = mockMvc.perform(get("/changes").param("project", workspace.projectId().toString())
                        .session(workspace.member()))
                .andReturn().getResponse().getContentAsString();
        assertThat(excluded).contains("Folded into #21 in 0.2.0 and rejected from it, then excluded from releases, "
                        + "so no release offers it again. Folded by")
                .doesNotContain("so it stays available");
        mockMvc.perform(get("/changes").param("project", workspace.projectId().toString()).param("lang", "vi")
                        .session(workspace.member()))
                .andExpect(content().string(containsString("Đã gộp vào #21 trong 0.2.0 và bị từ chối khỏi release đó, "
                        + "rồi bị loại khỏi mọi release, nên không release nào đưa ra nó nữa. Gộp bởi")))
                .andExpect(content().string(not(containsString("nên vẫn còn để thêm"))));
    }

    // Point 2, for a story more than one published code change carries.
    @Test
    void theShippedReasonNamesEveryCodeChangeThatCarriesTheStoryLatestFirst() throws Exception {
        Workspace workspace = workspace();
        published(workspace, "0.1.0", code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12));
        published(workspace, "0.2.0", code(workspace, 22, "feat(schedule): schedule time zones", APP_12));
        tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules", "https://acme.atlassian.net/browse/APP-12");
        String page = created(workspace, "0.3.0").substring("/api".length());

        mockMvc.perform(get(page).session(workspace.admin()))
                .andExpect(content().string(containsString("APP-12: its work shipped in 0.1.0 with #21.")))
                .andExpect(content().string(containsString("APP-12: its work shipped in 0.2.0 with #22.")))
                .andExpect(content().string(containsString(
                        "APP-12 shipped with #22 in 0.2.0, #21 in 0.1.0, which carry its release-note entries.")));
        mockMvc.perform(get(page).param("lang", "vi").session(workspace.admin()))
                .andExpect(content().string(containsString("APP-12 đã được phát hành cùng #22 trong 0.2.0, #21 trong 0.1.0, "
                        + "những thay đổi mang mục release note của nó.")));
        // Add all available names the same carriers in the same order.
        mockMvc.perform(post(page + "/changes").session(workspace.admin()).with(csrf()).param("allAvailable", "true"))
                .andExpect(flash().attribute(UiNotice.FLASH_ATTRIBUTE, new UiNotice(UiNotice.Severity.INFO,
                        "ui.release.leftOutShipped", List.of(1, "APP-12 (#22, 0.2.0; #21, 0.1.0)"))));
    }

    // The shipped marks above the form list the carriers in the order the prefilled reason does.
    @Test
    void theShippedMarksListTheCarriersLatestFirstWhereverTheStoryAppears() throws Exception {
        Workspace workspace = workspace();
        published(workspace, "0.1.0", code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12));
        published(workspace, "0.2.0", code(workspace, 22, "feat(schedule): schedule time zones", APP_12));
        UUID story = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules", "https://acme.atlassian.net/browse/APP-12");
        String latest = "APP-12: its work shipped in 0.2.0 with #22.";
        String earliest = "APP-12: its work shipped in 0.1.0 with #21.";

        String available = created(workspace, "0.3.0").substring("/api".length());
        assertLatestFirst(page(workspace, available), "available-shipped-" + story, latest, earliest);

        String included = draft(workspace, "0.4.0", story);
        assertLatestFirst(page(workspace, included.substring("/api".length())), "included-shipped-" + story, latest, earliest);

        send(workspace.admin(), post(included + "/request-review"), null).andExpect(status().isOk());
        assertLatestFirst(page(workspace, included.substring("/api".length())), "review-shipped-" + story, latest, earliest);
    }

    private String page(Workspace workspace, String path) throws Exception {
        return mockMvc.perform(get(path).session(workspace.admin())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    // The mark with this id names the latest carrier before the earliest.
    private static void assertLatestFirst(String html, String id, String latest, String earliest) {
        int start = html.indexOf("id=\"" + id + "\"");
        assertThat(start).as("mark %s", id).isNotNegative();
        String mark = html.substring(start, html.indexOf("</p>", start));
        assertThat(mark).contains(latest, earliest);
        assertThat(mark.indexOf(latest)).as("mark %s", id).isLessThan(mark.indexOf(earliest));
    }

    // Point 5.
    @Test
    void aReviewerFoldsATrackerChangeIntoACodeChangeTheyChooseButNotIntoOneTheyDismissed() throws Exception {
        Workspace workspace = workspace();
        UUID guide = code(workspace, 27, "docs: S3 storage guide", null);
        UUID storage = code(workspace, 23, "feat(storage): S3-compatible storage profiles", null);
        UUID story = tracker(workspace, "JIRA", "APP-19", "APP-19: Document S3 storage",
                "https://acme.atlassian.net/browse/APP-19");
        jdbcTemplate.update("UPDATE changes SET security = true WHERE id = ?", story);
        UUID keyed = code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12);
        UUID suggested = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        String release = inReview(workspace, "0.2.0", guide, storage, story, keyed, suggested);
        String page = release.substring("/api".length());
        String folds = release + "/folds";

        mockMvc.perform(get(page).session(workspace.member()))
                .andExpect(content().string(containsString("id=\"fold-into-" + story + "\"")))
                .andExpect(content().string(containsString("#27 docs: S3 storage guide: becomes security")))
                .andExpect(content().string(not(containsString("id=\"fold-into-" + guide + "\""))));

        // What is refused, and why.
        send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(), "codeChangeId", guide.toString(),
                "removal", "REJECT"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_fold_decision"));
        send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(), "codeChangeId", guide.toString(),
                "removal", "EXCLUDE", "reason", "Documented by #27."))
                .andExpect(status().isForbidden());
        send(workspace.member(), post(folds), Map.of("trackerChangeId", guide.toString(), "codeChangeId", storage.toString(),
                "removal", "REJECT", "reason", "Not a pair."))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A fold takes a Jira or Linear change into a GitHub or GitLab change."));
        UUID outside = code(workspace, 40, "feat: elsewhere", null);
        send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(), "codeChangeId", outside.toString(),
                "removal", "REJECT", "reason", "Not here."))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "Both changes must be in this release. A tracker change that was folded or rejected has already left it."));
        // A change that is processing again, as a redelivery leaves it: unsettled, so Unknown.
        jdbcTemplate.update("UPDATE changes SET processing_status = 'PROCESSING', category = 'UNKNOWN', "
                + "category_display_name = 'Unknown', category_group = 'OTHER' WHERE id = ?", guide);
        send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(), "codeChangeId", guide.toString(),
                "removal", "REJECT", "reason", "Documented by #27."))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("change_processing"));
        jdbcTemplate.update("UPDATE changes SET processing_status = 'COMPLETED' WHERE id = ?", guide);
        // It would mark #27 security, which records its review; an Unknown change cannot have one as it is.
        send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(), "codeChangeId", guide.toString(),
                "removal", "REJECT", "reason", "Documented by #27."))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Give the code change a category")));
        jdbcTemplate.update("UPDATE changes SET category = 'DOCUMENTATION', category_display_name = 'Documentation', "
                + "category_group = 'DOCUMENTATION' WHERE id = ?", guide);

        // A dismissed pair is refused, while the same story still folds into another code change.
        send(workspace.member(), put(release + "/folding-suggestions/" + suggested + "/decision"),
                Map.of("codeChangeId", keyed.toString(), "decision", "DISMISS"))
                .andExpect(status().isOk());
        send(workspace.member(), post(folds), Map.of("trackerChangeId", suggested.toString(), "codeChangeId", keyed.toString(),
                "removal", "REJECT", "reason", REASON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "This pair was marked as not the same work in this release, so it cannot be folded. Choose another code change."));
        send(workspace.member(), post(folds), Map.of("trackerChangeId", suggested.toString(), "codeChangeId", storage.toString(),
                "removal", "REJECT", "reason", "Quartz schedules shipped with the storage work."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.foldDecisions[?(@.codeChangeId == '" + storage + "')].evidence").value("CHOSEN"))
                .andExpect(jsonPath("$.foldDecisions[?(@.codeChangeId == '" + keyed + "')].decision").value("DISMISSED"));

        // The chosen fold: issue kept, flag carried as a recorded review, read as of review.
        String folded = send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(),
                        "codeChangeId", guide.toString(), "removal", "REJECT", "reason", "APP-19 is the guide #27 adds."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[?(@.id == '" + story + "')]").isEmpty())
                .andExpect(jsonPath("$.changes[?(@.id == '" + guide + "')].security").value(true))
                .andExpect(jsonPath("$.decisions[?(@.changeId == '" + guide + "')].foldedChangeId").value(story.toString()))
                .andExpect(jsonPath("$.decisions[?(@.changeId == '" + guide + "')].reviewerName").value("Member"))
                .andExpect(jsonPath("$.linkedIssueRead").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(folded, "$.foldDecisions[?(@.trackerChangeId == '" + story + "')].evidence"))
                .containsExactly("CHOSEN");
        assertThat(JsonPath.<List<String>>read(folded, "$.foldDecisions[?(@.trackerChangeId == '" + story + "')].reason"))
                .containsExactly("APP-19 is the guide #27 adds.");
        String linked = jdbcTemplate.queryForObject("SELECT linked_issues::text FROM changes WHERE id = ?", String.class, guide);
        assertThat(JsonPath.<List<String>>read(linked, "$[*].key")).containsExactly("APP-19");
        assertThat(jdbcTemplate.queryForObject("SELECT reviewer_name FROM changes WHERE id = ?", String.class, guide))
                .isEqualTo("Member");
        mockMvc.perform(get(page).session(workspace.member()))
                .andExpect(content().string(containsString(
                        "APP-19 was folded in by Member, who chose this change: APP-19 is the guide #27 adds.")))
                .andExpect(content().string(containsString("Marked security when APP-19 was folded in.")));
        send(workspace.member(), post(folds), Map.of("trackerChangeId", story.toString(), "codeChangeId", storage.toString(),
                "removal", "REJECT", "reason", "Again."))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_fold_decision"));
    }

    // Exclude: already shipped is a page of its own; the exclusion it calls refuses a member
    // itself, past any URL rule.
    @Test
    void theExclusionItselfRefusesAMemberWhicheverPathCallsIt() throws Exception {
        Workspace workspace = workspace();
        UUID story = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules", "https://acme.atlassian.net/browse/APP-12");
        ChangeExclusionRequest request = new ChangeExclusionRequest();
        request.setReason("APP-12 shipped with #21 in 0.1.0, which carries its release-note entry.");

        assertThatThrownBy(() -> exclusionService.exclude(principal(workspace.member()), workspace.projectId(), story, request))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(jdbcTemplate.queryForObject("SELECT excluded_at IS NULL FROM changes WHERE id = ?", Boolean.class, story))
                .isTrue();
        exclusionService.exclude(principal(workspace.admin()), workspace.projectId(), story, request);
        assertThatThrownBy(() -> exclusionService.include(principal(workspace.member()), workspace.projectId(), story))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(jdbcTemplate.queryForObject("SELECT excluded_at IS NOT NULL FROM changes WHERE id = ?", Boolean.class, story))
                .isTrue();
    }

    @Test
    void aChosenFoldOfASuggestedPairDecidesThatSuggestionWithItsOwnEvidence() throws Exception {
        Workspace workspace = workspace();
        UUID code = code(workspace, 21, "feat(schedule): Quartz backup schedules", APP_12);
        UUID tracker = tracker(workspace, "JIRA", "APP-12", "APP-12: Quartz schedules",
                "https://acme.atlassian.net/browse/APP-12");
        String release = inReview(workspace, "0.2.0", code, tracker);
        // The page posts the reviewer's own fold; the suggestion it matches is decided by it.
        mockMvc.perform(post(release.substring("/api".length()) + "/folds").session(workspace.member()).with(csrf())
                        .param("trackerChangeId", tracker.toString()).param("codeChangeId", code.toString())
                        .param("removal", "REJECT").param("reason", REASON))
                .andExpect(redirectedUrl(release.substring("/api".length())));
        send(workspace.member(), get(release), null)
                .andExpect(jsonPath("$.foldingSuggestions.length()").value(0))
                .andExpect(jsonPath("$.foldDecisions[0].evidence").value("LINKED_KEY"))
                .andExpect(jsonPath("$.foldDecisions[0].reason").value(REASON));
    }

    // A reject as V35 to V42 recorded it, with no reason: written past the rule V43 adds, then
    // the rule is put back exactly as V43 adds it.
    private void recordedBeforeV43(UUID release, UUID tracker, UUID code, Workspace workspace) {
        jdbcTemplate.execute("ALTER TABLE release_fold_decisions DROP CONSTRAINT release_fold_decisions_acceptance_reason");
        try {
            jdbcTemplate.update("""
                    INSERT INTO release_fold_decisions (release_id, tracker_change_id, code_change_id, organization_id,
                        project_id, evidence, issue_key, decision, removal, reason, decided_by, decider_name, decided_at)
                    VALUES (?, ?, ?, ?, ?, 'LINKED_KEY', 'APP-12', 'ACCEPTED', 'REJECTED', NULL,
                        (SELECT id FROM app_users WHERE role = 'ADMIN'), 'Owner', TIMESTAMPTZ '2026-11-09 04:16:20+00')
                    """, release, tracker, code, workspace.organizationId(), workspace.projectId());
        } finally {
            jdbcTemplate.execute("ALTER TABLE release_fold_decisions ADD CONSTRAINT release_fold_decisions_acceptance_reason "
                    + "CHECK (decision <> 'ACCEPTED' OR reason IS NOT NULL) NOT VALID");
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

    // A release of these changes, reviewed, approved, and published.
    private UUID published(Workspace workspace, String version, UUID... changes) throws Exception {
        String release = inReview(workspace, version, changes);
        for (UUID change : changes) {
            send(workspace.admin(), put(release + "/changes/" + change + "/decision"),
                    Map.of("action", "APPROVE", "category", "FEATURE", "breaking", false, "security", false))
                    .andExpect(status().isOk());
        }
        send(workspace.admin(), post(release + "/approve"), null).andExpect(status().isOk());
        send(workspace.admin(), post(release + "/publish"), null).andExpect(status().isOk());
        return UUID.fromString(release.substring(release.lastIndexOf('/') + 1));
    }

    private String inReview(Workspace workspace, String version, UUID... changes) throws Exception {
        String release = draft(workspace, version, changes);
        send(workspace.admin(), post(release + "/request-review"), null).andExpect(status().isOk());
        return release;
    }

    private String draft(Workspace workspace, String version, UUID... changes) throws Exception {
        String release = created(workspace, version);
        send(workspace.admin(), post(release + "/changes"), Map.of("changeIds", List.of(changes))).andExpect(status().isOk());
        return release;
    }

    private String created(Workspace workspace, String version) throws Exception {
        String created = send(workspace.admin(), post("/api/projects/" + workspace.projectId() + "/releases"),
                Map.of("version", version)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return "/api/projects/" + workspace.projectId() + "/releases/" + JsonPath.read(created, "$.id");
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
                type.equals("JIRA") ? workspace.jira() : workspace.linear(), type, key,
                Integer.parseInt(key.substring(key.indexOf('-') + 1)), title, url);
        return id;
    }

    // An Organization with a GitHub, a Jira, and a Linear source, an administrator and a member.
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

    private static ChangeExclusionRequest exclusion(String reason) {
        ChangeExclusionRequest request = new ChangeExclusionRequest();
        request.setReason(reason);
        return request;
    }

    // The signed-in person a session holds, as a controller receives them.
    private static ReleaseFlowPrincipal principal(MockHttpSession session) {
        SecurityContext context = (SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        return (ReleaseFlowPrincipal) context.getAuthentication().getPrincipal();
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
