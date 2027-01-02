package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

class AudienceReleaseNoteIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String NARRATIVES = """
            {"operator":"Watch the export queue.","contributor":"Use ExportJob instead of TableExporter.",
             "end_user":"Download any table.","leadership":"Customers asked for this most."}""";
    private static final String OPERATOR_NOTE = """
            # Release 1.4.0

            ## What's New

            This release includes 1 change: 1 new feature.

            ## ✨ New Features

            - **Tables export as CSV.** ([#1](https://github.com/acme/releaseflow/pull/1)) — Watch the export queue.
              - Why: Users asked.
              - Detail: Streams rows.
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        // Published releases reject DELETE by design; TRUNCATE bypasses row triggers.
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void approvalWritesADifferentNoteForEveryAudience() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", NARRATIVES);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/note-previews").session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].audienceCode").value(contains("contributor", "end_user", "operator", "support")))
                .andExpect(jsonPath("$[2].content").value(OPERATOR_NOTE));

        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes.length()").value(4))
                .andExpect(jsonPath("$.notes[*].audienceName").value(contains("Contributor", "End user", "Operator", "Support")))
                .andExpect(jsonPath("$.notes[0].content", containsString(
                        "([#1](https://github.com/acme/releaseflow/pull/1)) — Use ExportJob instead of TableExporter.\n"
                                + "  - Why: Users asked.\n  - Implementation: Streams rows.\n")))
                .andExpect(jsonPath("$.notes[1].content", containsString(
                        "## ✨ New Features\n\n- **Tables export as CSV.** — Download any table.\n")))
                .andExpect(jsonPath("$.notes[1].content", not(containsString("Why:"))))
                .andExpect(jsonPath("$.notes[2].content").value(OPERATOR_NOTE))
                .andExpect(jsonPath("$.notes[2].language").value("en"))
                .andExpect(jsonPath("$.notes[2].autoRerender").value(true));

        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$.length()").value(4));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT template_body_snapshot FROM release_audience_notes WHERE release_id = ? AND audience_code = 'operator'",
                String.class, releaseId
        )).contains("  - Detail: {{.}}");
    }

    @Test
    void anotherAudienceGetsItsOwnNoteWithoutAnyCodeChange() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        mockMvc.perform(post("/api/audiences")
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"leadership","displayName":"Leadership","communicationIntent":"Business impact.",
                                 "templateBody":"* {{whatChanged}}{{#narrative}} ({{.}}){{/narrative}}"}
                                """))
                .andExpect(status().isCreated());
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", NARRATIVES);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes.length()").value(5))
                .andExpect(jsonPath("$.notes[2].audienceCode").value("leadership"))
                .andExpect(jsonPath("$.notes[2].content", containsString(
                        "## ✨ New Features\n\n* Tables export as CSV. (Customers asked for this most.)\n")));
    }

    @Test
    void notesCanBeEditedOnlyWhileTheReleaseIsApproved() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        editNote(owner, projectId, releaseId, UUID.randomUUID(), "# Mine")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));

        String approved = approveRemaining(owner, projectId, releaseId).andReturn().getResponse().getContentAsString();
        UUID operatorNote = UUID.fromString(JsonPath.read(approved, "$.notes[2].id"));

        editNote(owner, projectId, releaseId, operatorNote, "# Release 1.4.0\r\n\r\nHand written.  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes[2].content").value("# Release 1.4.0\n\nHand written.\n"))
                .andExpect(jsonPath("$.notes[2].autoRerender").value(false))
                .andExpect(jsonPath("$.notes[2].lastEditorName").value("Mai Tran"))
                .andExpect(jsonPath("$.notes[1].autoRerender").value(true));
        editNote(owner, projectId, releaseId, operatorNote, "   ")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        editNote(owner, projectId, releaseId, UUID.randomUUID(), "# Other")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("release_note_not_found"));
    }

    @Test
    void editingASummaryRendersTheAutomaticNotesAgain() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        UUID outside = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "fix: other export bug", "FIX", false, false, null);
        UUID releaseId = createDraft(owner, projectId, "1.4.0");
        addChanges(owner, projectId, releaseId, "{\"changeIds\":[\"%s\"]}".formatted(change));

        editSummary(owner, projectId, releaseId, change, "Draft summary.", Map.of())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        // A change without an AI summary gets one written by a person.
        editSummary(owner, projectId, releaseId, change, "Tables export as CSV.", Map.of("end_user", "Download any table."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].neutralSummary.whatChanged").value("Tables export as CSV."))
                // Callers written before ADR-0035 send and read a plain string, which is a full
                // body without a headline.
                .andExpect(jsonPath("$.changes[0].audienceNarratives.end_user").value("Download any table."))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.body").value("Download any table."))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.relevance").value("FULL"))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.headline").value(""))
                .andExpect(jsonPath("$.changes[0].summaryEditorName").value("Mai Tran"))
                .andExpect(jsonPath("$.changes[0].contentLanguage").value("en"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM change_reviews", Integer.class))
                .as("a summary edit is not a review (ADR-0048)").isZero();
        editSummary(owner, projectId, releaseId, outside, "Not in this release.", Map.of())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("change_not_found"));
        editSummary(owner, projectId, releaseId, change, "  ", Map.of())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));

        String approved = approveRemaining(owner, projectId, releaseId).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(approved, "$.notes[1].content")).contains("- **Tables export as CSV.** — Download any table.");
        UUID operatorNote = UUID.fromString(JsonPath.read(approved, "$.notes[2].id"));
        editNote(owner, projectId, releaseId, operatorNote, "# Kept by hand").andExpect(status().isOk());

        editSummary(owner, projectId, releaseId, change, "Any table exports as CSV.",
                Map.of("end_user", "Save tables as spreadsheets.", "unknown_audience", "Dropped."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].audienceNarratives.unknown_audience").doesNotExist())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.unknown_audience").doesNotExist())
                .andExpect(jsonPath("$.notes[0].content", containsString("- **Any table exports as CSV.** ([#1]")))
                .andExpect(jsonPath("$.notes[1].content", containsString("- **Any table exports as CSV.** — Save tables as spreadsheets.")))
                .andExpect(jsonPath("$.notes[2].content").value("# Kept by hand\n"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT summary_editor_name FROM changes WHERE id = ?", String.class, change)).isEqualTo("Mai Tran");
    }

    @Test
    void returningToDraftDropsTheNotesAndApprovingAgainWritesNewOnes() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);

        action(owner, projectId, releaseId, "return-to-draft")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes.length()").value(0));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_audience_notes", Integer.class)).isZero();

        approve(owner, projectId, releaseId).andExpect(jsonPath("$.notes.length()").value(4));
    }

    @Test
    void publishingFreezesTheNotesWhichCanBeDownloaded() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", NARRATIVES);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0/rc 1");
        String approved = approve(owner, projectId, releaseId).andReturn().getResponse().getContentAsString();
        UUID operatorNote = UUID.fromString(JsonPath.read(approved, "$.notes[2].id"));
        action(owner, projectId, releaseId, "publish").andExpect(status().isOk());

        editNote(owner, projectId, releaseId, operatorNote, "# Too late")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_published"));
        editSummary(owner, projectId, releaseId, change, "Too late.", Map.of())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_published"));

        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/download", operatorNote)
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/markdown;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"1.4.0-rc-1-operator-en.md\""))
                .andExpect(content().string(containsString("# Release 1.4.0/rc 1\n")))
                .andExpect(content().string(containsString("— Watch the export queue.")));
    }

    @Test
    void approvedReleasesWithoutNotesCannotBePublished() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);
        jdbcTemplate.update("DELETE FROM release_audience_notes WHERE release_id = ?", releaseId);

        action(owner, projectId, releaseId, "publish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_notes_missing"));
    }

    @Test
    void aTemplateThatCannotRenderBlocksApproval() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        // Only a template changed outside the application can fail; saving validates it.
        jdbcTemplate.update("UPDATE audience_definitions SET template_body = '{{userImpact}}' WHERE code = 'end_user'");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        decideAllAndApprove(owner, projectId, releaseId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_render_failed"))
                .andExpect(jsonPath("$.detail", containsString("End user")));
        mockMvc.perform(get(releaseApi(projectId, releaseId)).session(owner.session()))
                .andExpect(jsonPath("$.status").value("IN_REVIEW"));
        mockMvc.perform(get("/projects/{p}/releases/{r}", projectId, releaseId).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("The template of the End user audience could not be rendered.")));
    }

    @Test
    void anAudienceWithNotesCannotBeDeleted() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        String approved = approve(owner, projectId, releaseId).andReturn().getResponse().getContentAsString();
        String operator = JsonPath.read(approved, "$.notes[2].audienceId");

        mockMvc.perform(delete("/api/audiences/{id}", operator).session(owner.session()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("audience_in_use"));
        mockMvc.perform(put("/api/audiences/{id}", operator)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Ops\",\"templateBody\":\"{{whatChanged}}\"}"))
                .andExpect(status().isOk());
        // The note keeps the name and template it was written with.
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[2].audienceName").value("Operator"))
                .andExpect(jsonPath("$[2].content", containsString("- **add table export** ([#1]")));
    }

    @Test
    void notesStayInsideTheTenant() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        Owner other = registerAndLogin("other@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        String approved = approve(owner, projectId, releaseId).andReturn().getResponse().getContentAsString();
        UUID note = UUID.fromString(JsonPath.read(approved, "$.notes[0].id"));

        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("release_not_found"));
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/download", note).session(other.session()))
                .andExpect(status().isNotFound());
        editNote(other, projectId, releaseId, note, "# Taken").andExpect(status().isNotFound());
        editSummary(other, projectId, releaseId, change, "Taken.", Map.of()).andExpect(status().isNotFound());
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[0].autoRerender").value(true));
    }

    @Test
    void aReleasePublishedBeforeAudiencesIsShownFromItsLegacyNote() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID releaseId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO releases (id, organization_id, project_id, version, status, created_at, updated_at,
                                              published_at, published_by, publisher_name)
                        VALUES (?, ?, ?, '1.0.0', 'PUBLISHED', now(), now(), now(), ?, 'Mai Tran')
                        """, releaseId, owner.organizationId(), projectId, owner.userId());
        jdbcTemplate.update("""
                        INSERT INTO release_notes (release_id, organization_id, project_id, version, sections, markdown, published_at)
                        VALUES (?, ?, ?, '1.0.0', '[{"title":"Features","items":[]}]', '# 1.0.0\n', now())
                        """, releaseId, owner.organizationId(), projectId);

        mockMvc.perform(get(releaseApi(projectId, releaseId)).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markdown").value("# 1.0.0\n"))
                .andExpect(jsonPath("$.preview[0].title").value("Features"))
                .andExpect(jsonPath("$.notes.length()").value(0));
        mockMvc.perform(get("/projects/{p}/releases/{r}", projectId, releaseId).session(owner.session()))
                .andExpect(view().name("release-note"))
                .andExpect(content().string(containsString("id=\"legacy-note\"")))
                .andExpect(content().string(not(containsString("id=\"release-notes\""))));
    }

    @Test
    void theReleasePageEditsSummariesAndNotes() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        String releasePath = "/projects/" + projectId + "/releases/" + releaseId;
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        mockMvc.perform(get(releasePath).session(owner.session()))
                .andExpect(content().string(containsString("id=\"summary-" + change + "\"")))
                .andExpect(content().string(containsString("name=\"narratives[end_user].relevance\"")))
                .andExpect(content().string(containsString("name=\"narratives[end_user].headline\"")))
                .andExpect(content().string(containsString("name=\"narratives[end_user].body\"")))
                .andExpect(content().string(containsString("aria-label=\"Release note preview\"")));
        mockMvc.perform(post(releasePath + "/changes/" + change + "/summary").session(owner.session()).with(csrf())
                        .param("whatChanged", "")
                        .param("narratives[end_user].body", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Describe what changed.")));
        mockMvc.perform(post(releasePath + "/changes/" + change + "/summary").session(owner.session()).with(csrf())
                        .param("whatChanged", "Tables export as <b>CSV</b>.")
                        .param("whyChanged", "Users asked.")
                        .param("narratives[end_user].relevance", "FULL")
                        .param("narratives[end_user].headline", "")
                        .param("narratives[end_user].body", "Download any table.\r\n")
                        .param("narratives[operator].relevance", "FULL")
                        .param("narratives[operator].body", "")
                        .param("narratives[contributor].relevance", "NONE"))
                .andExpect(redirectedUrl(releasePath));
        mockMvc.perform(get(releasePath).session(owner.session()))
                .andExpect(content().string(containsString("Last written by Mai Tran.")))
                .andExpect(content().string(containsString("<strong>Tables export as &lt;b&gt;CSV&lt;/b&gt;.</strong> — Download any table.")));

        String approved = approveRemaining(owner, projectId, releaseId).andReturn().getResponse().getContentAsString();
        UUID endUserNote = UUID.fromString(JsonPath.read(approved, "$.notes[1].id"));
        mockMvc.perform(post(releasePath + "/notes/" + endUserNote).session(owner.session()).with(csrf())
                        .param("content", "# Release 1.4.0\r\n\r\nFor everyone."))
                .andExpect(redirectedUrl(releasePath));
        mockMvc.perform(get(releasePath).session(owner.session()))
                .andExpect(content().string(containsString(">Manual</span>")))
                .andExpect(content().string(containsString("Edited by Mai Tran")))
                .andExpect(content().string(containsString("<p>For everyone.</p>")));
        mockMvc.perform(post(releasePath + "/notes/" + endUserNote).session(owner.session()).with(csrf())
                        .param("content", " "))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("A release note cannot be empty.")));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT audience_narratives -> 'end_user' ->> 'body' FROM changes WHERE id = ?", String.class, change
        )).isEqualTo("Download any table.");
        // A full narrative with nothing in it is no narrative; none is kept, so the note leaves the change out.
        assertThat(jdbcTemplate.queryForObject(
                "SELECT jsonb_exists(audience_narratives, 'operator') FROM changes WHERE id = ?", Boolean.class, change)).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT audience_narratives -> 'contributor' ->> 'relevance' FROM changes WHERE id = ?", String.class, change
        )).isEqualTo("NONE");
    }

    @Test
    void aChangeWithOnlyAShortTitleWaitsForAPersonToWriteItsSummary() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID bare = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 28, "fix", "FIX", false, false, null);
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 29, "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        decideAllAndApprove(owner, projectId, releaseId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("change_summary_required"))
                .andExpect(jsonPath("$.detail", containsString("#28")))
                .andExpect(jsonPath("$.detail", not(containsString("#29"))));
        mockMvc.perform(get("/projects/{p}/releases/{r}", projectId, releaseId).session(owner.session()))
                .andExpect(content().string(containsString(">Needs a summary</a>")))
                .andExpect(content().string(containsString("Its title is too short to stand alone in a note, and its description gives too little")));

        summary(owner, projectId, releaseId, bare, """
                {"whatChanged":"Exports are written to EXPORT_PATH.","migrationStep":"Rename EXPORT_DIR to EXPORT_PATH.",
                 "migrationKind":"NONE"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        summary(owner, projectId, releaseId, bare, """
                {"whatChanged":"Exports are written to EXPORT_PATH.","migrationStep":"Rename EXPORT_DIR to EXPORT_PATH.",
                 "migrationKind":"REQUIRED","limitations":"Imports still read from IMPORT_DIR."}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 28)].neutralSummary.migrationKind")
                        .value(contains("REQUIRED")));

        approveRemaining(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[2].content", containsString(
                        "  - Limitations: Imports still read from IMPORT_DIR.\n"
                                + "  - Required step: Rename EXPORT_DIR to EXPORT_PATH.\n")));
    }

    // ADR-0035: Edit summary takes a relevance, a headline, and a body per audience, and the
    // notes follow them.
    @Test
    void editSummaryTakesARelevanceAHeadlineAndABodyForEachAudience() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        summary(owner, projectId, releaseId, change, """
                {"whatChanged":"Tables export as CSV.","whyChanged":"Users asked.","technicalDetail":"Rows stream.",
                 "narratives":{
                   "operator":{"relevance":"BRIEF","headline":"  Exports\\nqueue in the background. ","body":"Watch the queue."},
                   "end_user":{"relevance":"NONE","headline":"","body":""},
                   "contributor":"Call ExportJob instead.",
                   "support":{"relevance":"FULL","headline":"","body":""}}}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.operator.relevance").value("BRIEF"))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.operator.headline").value("Exports queue in the background."))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.relevance").value("NONE"))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.contributor.body").value("Call ExportJob instead."))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.support").doesNotExist())
                // The field callers read before keeps one body string per audience.
                .andExpect(jsonPath("$.changes[0].audienceNarratives.operator").value("Watch the queue."))
                .andExpect(jsonPath("$.changes[0].audienceNarratives.end_user").value(""))
                .andExpect(jsonPath("$.changes[0].audienceNarratives.contributor").value("Call ExportJob instead."));

        approveRemaining(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[0].content", containsString("- **Tables export as CSV.** ([#1]")))
                .andExpect(jsonPath("$.notes[0].content", containsString("— Call ExportJob instead.")))
                .andExpect(jsonPath("$.notes[0].content", containsString("  - Why: Users asked.")))
                .andExpect(jsonPath("$.notes[1].content", containsString("Nothing in this release concerns this audience.")))
                .andExpect(jsonPath("$.notes[1].content", not(containsString("Tables export"))))
                .andExpect(jsonPath("$.notes[2].content", containsString("- **Exports queue in the background.** ([#1]")))
                .andExpect(jsonPath("$.notes[2].content", not(containsString("Why: Users asked."))));
    }

    @Test
    void anUnknownRelevanceIsRefused() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        summary(owner, projectId, releaseId, change, """
                {"whatChanged":"Tables export as CSV.","narratives":{"operator":{"relevance":"OFTEN","body":"x"}}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("malformed_request"));
    }

    @Test
    void aSummaryThatNamesNoMigrationKindKeepsItsStepUnspecified() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        summary(owner, projectId, releaseId, change, """
                {"whatChanged":"Tables export as CSV.","migrationStep":"No direct action is required."}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].neutralSummary.migrationKind").value("UNSPECIFIED"))
                .andExpect(jsonPath("$.changes[0].neutralSummary.limitations").value(""));

        approveRemaining(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[2].content", containsString("  - Migration: No direct action is required.\n")))
                .andExpect(jsonPath("$.notes[2].content", not(containsString("Required step"))));
    }

    // ADR-0035, amended 2026-12-25: a breaking change that is none for an audience reads as brief,
    // and its step is in the note all the same. A recommended one stays out of the end users'.
    @Test
    void aBreakingChangeThatIsNoneForEveryAudienceStillPrintsItsStep() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID conditional = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat!: refuse plain HTTP", "FEATURE", true, true, null);
        UUID recommended = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "feat!: rotate keys yearly", "FEATURE", true, true, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        summary(owner, projectId, releaseId, conditional, unconcerned("Plain HTTP is refused.",
                "If you connect over HTTP, set allow-plain-http=true.", "CONDITIONAL")).andExpect(status().isOk());
        summary(owner, projectId, releaseId, recommended, unconcerned("Keys rotate yearly.",
                "Rotate your keys now.", "RECOMMENDED")).andExpect(status().isOk());

        List<String> notes = JsonPath.read(approveRemaining(owner, projectId, releaseId)
                .andReturn().getResponse().getContentAsString(), "$.notes[*].content");

        assertThat(notes).hasSize(4).allSatisfy(note -> assertThat(note)
                .contains("  - If it applies to you: If you connect over HTTP, set allow-plain-http=true.\n")
                .doesNotContain("Why: Users asked."));
        assertThat(notes.stream().map(note -> note.contains("  - Recommended step: Rotate your keys now.")).toList())
                .as("contributor, end user, operator, support").containsExactly(true, false, true, true);
    }

    // V48 changes an audience's template, never the copy a note was written with: an approved note
    // written before it keeps the old one when a summary edit renders it again, and so does the
    // published note when it is rendered again. Approving again takes the new one.
    @Test
    void aNoteApprovedBeforeTheTemplateChangedKeepsTheTemplateItWasWrittenWith() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: refuse plain HTTP", "FEATURE", false, false, null);
        String shipped = jdbcTemplate.queryForObject(
                "SELECT template_body FROM audience_definitions WHERE organization_id = ? AND code = 'operator'",
                String.class, owner.organizationId());
        // The operator template 1.5.1 shipped: the conditional step inside the brief section.
        String before = shipped.replace("{{#migrationConditional}}", "{{^brief}}\n{{#migrationConditional}}") + "{{/brief}}\n";
        operatorTemplate(owner, before);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        summary(owner, projectId, releaseId, change, briefForOperators("Plain HTTP is refused.")).andExpect(status().isOk());
        approveRemaining(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[2].content", not(containsString("If it applies to you"))));

        operatorTemplate(owner, shipped);

        summary(owner, projectId, releaseId, change, briefForOperators("The client refuses plain HTTP."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes[2].content", containsString("- **The client refuses plain HTTP.**")))
                .andExpect(jsonPath("$.notes[2].content", not(containsString("If it applies to you"))));
        action(owner, projectId, releaseId, "return-to-draft").andExpect(status().isOk());
        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[2].content", containsString("  - If it applies to you: Set allow-plain-http=true.\n")));

        // Published with the new template; with the old one back, rendering again still prints the step.
        String published = action(owner, projectId, releaseId, "publish").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        operatorTemplate(owner, before);
        String noteId = JsonPath.read(published, "$.notes[2].id");
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/correction-preview", noteId)
                        .param("origin", "RENDERED")
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.content", containsString("If it applies to you")));
    }

    private void operatorTemplate(Owner owner, String body) {
        jdbcTemplate.update("UPDATE audience_definitions SET template_body = ? WHERE organization_id = ? AND code = 'operator'",
                body, owner.organizationId());
    }

    private static String briefForOperators(String whatChanged) {
        return """
                {"whatChanged":"%s","migrationStep":"Set allow-plain-http=true.","migrationKind":"CONDITIONAL",
                 "narratives":{"operator":{"relevance":"BRIEF","headline":"","body":"Review clients that use HTTP."}}}"""
                .formatted(whatChanged);
    }

    private static String unconcerned(String whatChanged, String step, String kind) {
        String none = "{\"relevance\":\"NONE\",\"headline\":\"\",\"body\":\"\"}";
        return """
                {"whatChanged":"%1$s","whyChanged":"Users asked.","migrationStep":"%2$s","migrationKind":"%3$s",
                 "narratives":{"operator":%4$s,"contributor":%4$s,"end_user":%4$s,"support":%4$s}}"""
                .formatted(whatChanged, step, kind, none);
    }

    @Test
    void aSummaryStoredBeforeMigrationKindsPrintsItsStepUnderTheNeutralLabel() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 25,
                "fix: derive a key per target", "FIX", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Each target has its own key.", NARRATIVES);
        jdbcTemplate.update("""
                UPDATE changes SET neutral_summary = neutral_summary || '{"migrationStep":"No direct action is required."}'
                WHERE id = ?""", change);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.changes[0].neutralSummary.migrationKind").value("UNSPECIFIED"))
                .andExpect(jsonPath("$.notes[2].content", containsString("  - Migration: No direct action is required.\n")))
                .andExpect(jsonPath("$.notes[2].content", not(containsString("Required step"))));
    }

    // #113, ADR-0035 amended 2026-12-23: a sentence left out of a narrative is never in a note, and a
    // person's edit writes the narrative anew, with nothing left out.
    @Test
    void aSentenceLeftOutOfANarrativeIsNeverInANoteAndAPersonsEditClearsIt() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", """
                {"end_user":{"relevance":"FULL","headline":"","body":"Download any table.",
                             "leftOut":"No action is required from users."},
                 "operator":"Watch the export queue."}""");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        String approved = approve(owner, projectId, releaseId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.leftOut")
                        .value("No action is required from users."))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.operator.leftOut").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(approved, "$.notes[*].content"))
                .isNotEmpty()
                .allSatisfy(note -> assertThat(note).doesNotContain("No action is required"))
                .anySatisfy(note -> assertThat(note).contains("Download any table."));

        editSummary(owner, projectId, releaseId, change, "Tables export as CSV.",
                Map.of("end_user", "Download any table.", "operator", "Watch the export queue."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.body").value("Download any table."))
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.leftOut").doesNotExist());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT jsonb_exists(audience_narratives -> 'end_user', 'leftOut') FROM changes WHERE id = ?",
                Boolean.class, change)).isFalse();
    }

    // #111, ADR-0035 amended 2026-12-31: the passage belongs to the AI's words. A person's edit keeps
    // it only beside a narrative it left alone, and it never reaches a note.
    @Test
    void aPassageIsNeverInANoteAndGoesWithTheWordsAPersonReplaces() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", """
                {"end_user":{"relevance":"FULL","headline":"","body":"Download any table.","evidence":"the quoted passage"},
                 "operator":{"relevance":"FULL","headline":"","body":"Watch the export queue.","evidence":"the quoted passage"},
                 "support":{"relevance":"FULL","headline":"","body":"Exports are faster.","evidence":""}}""");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        String approved = approve(owner, projectId, releaseId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.evidence").value("the quoted passage"))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(approved, "$.notes[*].content"))
                .isNotEmpty()
                .allSatisfy(note -> assertThat(note).doesNotContain("the quoted passage"))
                .anySatisfy(note -> assertThat(note).contains("Download any table."));

        editSummary(owner, projectId, releaseId, change, "Tables export as CSV.",
                Map.of("end_user", "Download any table as CSV.", "operator", "Watch the export queue.",
                        "support", "Exports open in a spreadsheet."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.end_user.evidence").doesNotExist())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.support.evidence").doesNotExist())
                .andExpect(jsonPath("$.changes[0].audienceNarrativeDetails.operator.evidence").value("the quoted passage"));
    }

    private ResultActions summary(Owner owner, UUID projectId, UUID releaseId, UUID changeId, String body) throws Exception {
        return mockMvc.perform(put(releaseApi(projectId, releaseId) + "/changes/{changeId}/summary", changeId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions editNote(Owner owner, UUID projectId, UUID releaseId, UUID noteId, String content) throws Exception {
        return mockMvc.perform(put(releaseApi(projectId, releaseId) + "/notes/{noteId}", noteId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"%s\"}".formatted(content.replace("\r", "\\r").replace("\n", "\\n"))));
    }

    private ResultActions editSummary(
            Owner owner,
            UUID projectId,
            UUID releaseId,
            UUID changeId,
            String whatChanged,
            Map<String, String> narratives
    ) throws Exception {
        StringBuilder json = new StringBuilder("{");
        narratives.forEach((code, text) -> json.append(json.length() > 1 ? "," : "")
                .append('"').append(code).append("\":\"").append(text).append('"'));
        json.append('}');
        return mockMvc.perform(put(releaseApi(projectId, releaseId) + "/changes/{changeId}/summary", changeId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"whatChanged":"%s","whyChanged":"Users asked.","technicalDetail":"","migrationStep":"",
                         "narratives":%s}""".formatted(whatChanged, json)));
    }

    private ResultActions action(Owner owner, UUID projectId, UUID releaseId, String action) throws Exception {
        return mockMvc.perform(post(releaseApi(projectId, releaseId) + "/" + action)
                .session(owner.session())
                .with(csrf()));
    }

    private ResultActions approve(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        return approveRemaining(owner, projectId, releaseId);
    }

    private ResultActions approveRemaining(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        return decideAllAndApprove(owner, projectId, releaseId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedAt", notNullValue()));
    }

    // Approves every change as shown, then asks to approve the release.
    private ResultActions decideAllAndApprove(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        String release = mockMvc.perform(get(releaseApi(projectId, releaseId)).session(owner.session()))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> changes = JsonPath.read(release, "$.changes");
        for (Map<String, Object> change : changes) {
            mockMvc.perform(put(releaseApi(projectId, releaseId) + "/changes/{changeId}/decision", change.get("id"))
                            .session(owner.session())
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"action\":\"APPROVE\",\"category\":\"%s\",\"breaking\":%s}".formatted(
                                    change.get("category").toString().toLowerCase(Locale.ROOT), change.get("breaking"))))
                    .andExpect(status().isOk());
        }
        return action(owner, projectId, releaseId, "approve");
    }

    private UUID createDraft(Owner owner, UUID projectId, String version) throws Exception {
        String body = mockMvc.perform(post("/api/projects/{projectId}/releases", projectId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"%s\"}".formatted(version)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID draftWithAllChanges(Owner owner, UUID projectId, String version) throws Exception {
        UUID releaseId = createDraft(owner, projectId, version);
        addChanges(owner, projectId, releaseId, "{\"allAvailable\":true}");
        return releaseId;
    }

    private void addChanges(Owner owner, UUID projectId, UUID releaseId, String body) throws Exception {
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/changes")
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    private UUID createProject(Owner owner) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects")
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ReleaseFlow\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private static String releaseApi(UUID projectId, UUID releaseId) {
        return "/api/projects/" + projectId + "/releases/" + releaseId;
    }

    private Owner registerAndLogin(String email) throws Exception {
        RegistrationRequest request = new RegistrationRequest();
        request.setOrganizationName(email);
        request.setDisplayName("Mai Tran");
        request.setEmail(email);
        request.setPassword("owner-password");
        RegistrationResult registration = registrationService.register(request);
        MvcResult login = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", email)
                        .param("password", "owner-password"))
                .andExpect(status().isFound())
                .andReturn();
        return new Owner(
                registration.organizationId(),
                registration.userId(),
                (MockHttpSession) login.getRequest().getSession(false)
        );
    }

    private record Owner(UUID organizationId, UUID userId, MockHttpSession session) {
    }
}
