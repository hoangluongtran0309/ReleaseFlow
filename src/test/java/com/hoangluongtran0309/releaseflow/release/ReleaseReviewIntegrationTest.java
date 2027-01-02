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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReleaseReviewIntegrationTest extends PostgreSqlIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        // Published releases reject DELETE by design; TRUNCATE bypasses row triggers.
        jdbcTemplate.execute("TRUNCATE release_term_checks, membership_changes, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM change_processing_jobs");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM integration_sources");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void approvesAReleaseOnceEveryChangeHasADecision() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID feature = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID unknown = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "Tidy the exporter", "UNKNOWN", false, true, null);
        UUID breaking = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 3,
                "fix!: rename config keys", "FIX", true, true, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        action(owner, projectId, releaseId, "approve")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        decide(owner, projectId, releaseId, feature, "APPROVE", "feature", false, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));

        action(owner, projectId, releaseId, "request-review")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.reviewedCount").value(0));

        mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"1.4.1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/changes", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"allAvailable\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        action(owner, projectId, releaseId, "request-review")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        action(owner, projectId, releaseId, "approve")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_review_incomplete"));

        // Approving confirms what the reviewer saw, so a different classification is stale.
        decide(owner, projectId, releaseId, feature, "APPROVE", "fix", false, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("classification_changed"));
        decide(owner, projectId, releaseId, unknown, "APPROVE", "unknown", false, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_change_review"))
                .andExpect(jsonPath("$.detail").value(containsString("Send EDIT")));
        // Naming a real category does not make an Approve of an Unknown change an edit.
        decide(owner, projectId, releaseId, unknown, "APPROVE", "fix", false, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_change_review"))
                .andExpect(jsonPath("$.detail").value(containsString("Send EDIT")));
        decide(owner, projectId, releaseId, unknown, "EDIT", "unknown", false, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_change_review"));
        mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision",
                        projectId, releaseId, feature)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\",\"category\":\"feature\",\"breaking\":false,\"note\":\"" + "n".repeat(2001) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.note").exists());
        mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision",
                        projectId, releaseId, feature)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"feature\",\"breaking\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.action").exists());

        decide(owner, projectId, releaseId, unknown, "EDIT", "maintenance", false, "  Tooling only.  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewedCount").value(1))
                .andExpect(jsonPath("$.decisions[0].changeId").value(unknown.toString()))
                .andExpect(jsonPath("$.decisions[0].action").value("EDIT"))
                .andExpect(jsonPath("$.decisions[0].reviewerName").value("Mai Tran"))
                .andExpect(jsonPath("$.decisions[0].note").value("Tooling only."))
                .andExpect(jsonPath("$.changes[1].category").value("MAINTENANCE"))
                .andExpect(jsonPath("$.changes[1].needsReview").value(false));
        decide(owner, projectId, releaseId, feature, "APPROVE", "feature", false, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewedCount").value(2));
        action(owner, projectId, releaseId, "approve")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_review_incomplete"));
        decide(owner, projectId, releaseId, breaking, "APPROVE", "fix", true, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewedCount").value(3));
        // A later decision on the same change replaces the earlier one.
        decide(owner, projectId, releaseId, feature, "EDIT", "feature", false, "Confirmed with support.")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewedCount").value(3));

        // Each decision reviews the change itself, as the Change Inbox does.
        Map<String, Object> edited = jdbcTemplate.queryForMap(
                "SELECT category, classification_source, needs_review, reviewed_by, reviewer_name FROM changes WHERE id = ?",
                unknown);
        assertThat(edited).containsEntry("category", "MAINTENANCE")
                .containsEntry("classification_source", "HUMAN")
                .containsEntry("needs_review", false)
                .containsEntry("reviewed_by", owner.userId())
                .containsEntry("reviewer_name", "Mai Tran");
        assertThat(jdbcTemplate.queryForMap("SELECT classification_source, reviewed_by FROM changes WHERE id = ?", feature))
                .containsEntry("classification_source", "RULES")
                .containsEntry("reviewed_by", owner.userId());
        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId).param("status", "reviewed")
                        .session(owner.session()))
                .andExpect(jsonPath("$[*].pullRequestNumber").value(containsInAnyOrder(1, 2, 3)));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT action FROM release_change_reviews WHERE change_id = ?", String.class, feature)).isEqualTo("EDIT");

        action(owner, projectId, releaseId, "approve")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approverName").value("Mai Tran"))
                .andExpect(jsonPath("$.approvedAt", notNullValue()));

        decide(owner, projectId, releaseId, feature, "APPROVE", "feature", false, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        mockMvc.perform(delete("/api/projects/{projectId}/releases/{releaseId}/changes/{changeId}", projectId, releaseId, feature)
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        action(owner, projectId, releaseId, "approve")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        mockMvc.perform(get("/api/projects/{projectId}/releases", projectId).session(owner.session()))
                .andExpect(jsonPath("$[0].status").value("APPROVED"))
                .andExpect(jsonPath("$[0].changeCount").value(3))
                .andExpect(jsonPath("$[0].reviewedCount").value(3));
        mockMvc.perform(get("/api/projects/{projectId}/release-assignments", projectId).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].changeId").value(containsInAnyOrder(
                        feature.toString(), unknown.toString(), breaking.toString())))
                .andExpect(jsonPath("$[0].releaseId").value(releaseId.toString()))
                .andExpect(jsonPath("$[0].version").value("1.4.0"))
                .andExpect(jsonPath("$[0].status").value("APPROVED"));
    }

    @Test
    void rejectsChangesDuringReviewAndReturnsToDraft() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID kept = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID rejected = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "fix: handle empty tables", "FIX", false, false, null);
        UUID empty = createDraft(owner, projectId, "0.9.0");
        action(owner, projectId, empty, "request-review")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_empty"));
        action(owner, projectId, empty, "return-to-draft")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));

        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, rejected, "APPROVE", "fix", false, null).andExpect(status().isOk());
        decide(owner, projectId, releaseId, kept, "APPROVE", "feature", false, null).andExpect(status().isOk());

        // Rejecting removes the change and its decision; it can join another release.
        mockMvc.perform(delete("/api/projects/{projectId}/releases/{releaseId}/changes/{changeId}", projectId, releaseId, rejected)
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.changes[*].pullRequestNumber").value(contains(1)))
                .andExpect(jsonPath("$.reviewedCount").value(1));
        mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}/available-changes", projectId, empty)
                        .session(owner.session()))
                .andExpect(jsonPath("$[*].pullRequestNumber").value(contains(2)));

        action(owner, projectId, releaseId, "return-to-draft")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.decisions.length()").value(0));
        assertThat(jdbcTemplate.queryForObject("SELECT reviewed_by FROM changes WHERE id = ?", UUID.class, kept))
                .isEqualTo(owner.userId());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM change_reviews", Integer.class))
                .as("a rejection and a return to draft add no row and keep the two decisions' rows (ADR-0048)").isEqualTo(2);

        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, kept, "APPROVE", "feature", false, null).andExpect(status().isOk());
        action(owner, projectId, releaseId, "approve").andExpect(status().isOk());
        action(owner, projectId, releaseId, "return-to-draft")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.approvedAt").doesNotExist())
                .andExpect(jsonPath("$.approverName").doesNotExist())
                .andExpect(jsonPath("$.reviewedCount").value(0));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_change_reviews", Long.class)).isZero();
        mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"1.4.1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("1.4.1"));
    }

    // #143's done-when (ADR-0048): a change reviewed by two people shows both reviews, in both
    // interface languages and in the API, after one of them is removed and after its release
    // returns to draft and is approved again. The removed member keeps the name recorded then.
    @Test
    void showsEveryReviewByTwoPeopleAfterOneIsRemovedAndTheReleaseIsApprovedAgain() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID lan = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at)
                VALUES (?, ?, 'lan@example.com', ?, 'Lan Nguyen', 'MEMBER', now())
                """, lan, owner.organizationId(), passwordEncoder.encode("member-password"));
        MockHttpSession lanSession = (MockHttpSession) mockMvc.perform(post("/login").with(csrf())
                        .param("email", "lan@example.com").param("password", "member-password"))
                .andExpect(status().isFound()).andReturn().getRequest().getSession(false);
        UUID projectId = createProject(owner);
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);

        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(lanSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"documentation\",\"breaking\":false}"))
                .andExpect(status().isOk());
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, changeId, "APPROVE", "documentation", false, "Lan checked the guide.")
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/members/{memberId}", lan).session(owner.session()).with(csrf()))
                .andExpect(status().is2xxSuccessful());
        action(owner, projectId, releaseId, "return-to-draft").andExpect(status().isOk());
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, changeId, "APPROVE", "documentation", false, null).andExpect(status().isOk());
        action(owner, projectId, releaseId, "approve").andExpect(status().isOk());

        for (String path : List.of("/api/projects/" + projectId + "/changes",
                "/api/projects/" + projectId + "/releases/" + releaseId)) {
            String prefix = path.endsWith("/changes") ? "$[0]" : "$.changes[0]";
            mockMvc.perform(get(path).session(owner.session()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(prefix + ".reviews[*].reviewerName").value(contains("Mai Tran", "Mai Tran", "Lan Nguyen")))
                    .andExpect(jsonPath(prefix + ".reviews[*].origin").value(contains("RELEASE_DECISION", "RELEASE_DECISION", "INBOX")))
                    .andExpect(jsonPath(prefix + ".reviews[2].reviewerId").value(lan.toString()))
                    .andExpect(jsonPath(prefix + ".reviews[2].corrected").value(true))
                    .andExpect(jsonPath(prefix + ".reviews[1].note").value("Lan checked the guide."));
        }
        assertThat(jdbcTemplate.queryForObject("SELECT password_hash IS NULL FROM app_users WHERE id = ?", Boolean.class, lan))
                .as("Lan was removed").isTrue();

        String inbox = "/changes";
        String reviewTab = "/projects/" + projectId + "/releases/" + releaseId;
        for (String page : List.of(inbox, reviewTab)) {
            mockMvc.perform(get(page).session(owner.session()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(matchesPattern("(?s).*id=\"review-history-" + changeId + "\".*Reviews \\(3\\).*"
                            + "Mai Tran.*deciding release 1\\.4\\.0: approved.*Confirmed the classification.*"
                            + "Mai Tran.*deciding release 1\\.4\\.0: approved.*Lan checked the guide\\..*"
                            + "Lan Nguyen.*in the Inbox.*Documentation.*Corrected the classification.*")));
            mockMvc.perform(get(page).param("lang", "vi").session(owner.session()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(matchesPattern("(?s).*id=\"review-history-" + changeId + "\".*Các lần review \\(3\\).*"
                            + "Mai Tran.*khi quyết định release 1\\.4\\.0: đã duyệt.*Xác nhận phân loại.*"
                            + "Mai Tran.*khi quyết định release 1\\.4\\.0: đã duyệt.*Lan checked the guide\\..*"
                            + "Lan Nguyen.*trong Hộp thay đổi.*Documentation.*Sửa lại phân loại.*")))
                    .andExpect(content().string(not(containsString("ui.reviewHistory."))));
        }
    }

    // ADR-0048: a return to draft deletes the decisions, never the reviews they recorded.
    @Test
    void keepsEveryReviewTheDecisionsRecordedAfterAReturnToDraftAndADiscard() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, changeId, "APPROVE", "feature", false, "Checked with the docs team.")
                .andExpect(status().isOk())
                // A write answers without the history; a read carries it.
                .andExpect(jsonPath("$.changes[0].reviews").doesNotExist());
        action(owner, projectId, releaseId, "return-to-draft").andExpect(status().isOk());
        mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"1.4.1\"}"))
                .andExpect(status().isOk());
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, changeId, "EDIT", "fix", true, null).andExpect(status().isOk());

        mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decisions.length()").value(1))
                .andExpect(jsonPath("$.changes[0].reviews.length()").value(2))
                .andExpect(jsonPath("$.changes[0].reviews[0].origin").value("RELEASE_DECISION"))
                .andExpect(jsonPath("$.changes[0].reviews[0].releaseId").value(releaseId.toString()))
                .andExpect(jsonPath("$.changes[0].reviews[0].releaseVersion").value("1.4.1"))
                .andExpect(jsonPath("$.changes[0].reviews[0].decision").value("EDIT"))
                .andExpect(jsonPath("$.changes[0].reviews[0].note").doesNotExist())
                .andExpect(jsonPath("$.changes[0].reviews[0].category.code").value("FIX"))
                .andExpect(jsonPath("$.changes[0].reviews[0].category.displayName").value("Fix"))
                .andExpect(jsonPath("$.changes[0].reviews[0].breaking").value(true))
                .andExpect(jsonPath("$.changes[0].reviews[0].corrected").value(true))
                .andExpect(jsonPath("$.changes[0].reviews[0].foldedChangeId").doesNotExist())
                .andExpect(jsonPath("$.changes[0].reviews[0].foldedChangeReference").doesNotExist())
                .andExpect(jsonPath("$.changes[0].reviews[1].releaseVersion").value("1.4.0"))
                .andExpect(jsonPath("$.changes[0].reviews[1].decision").value("APPROVE"))
                .andExpect(jsonPath("$.changes[0].reviews[1].note").value("Checked with the docs team."))
                .andExpect(jsonPath("$.changes[0].reviews[1].category.code").value("FEATURE"))
                .andExpect(jsonPath("$.changes[0].reviews[1].corrected").value(false))
                .andExpect(jsonPath("$.changes[0].reviews[1].reviewerId").value(owner.userId().toString()))
                .andExpect(jsonPath("$.changes[0].reviews[1].reviewerName").value("Mai Tran"));

        // The Review tab lists both, newest first, in the reader's language.
        mockMvc.perform(get("/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(matchesPattern("(?s).*id=\"review-history-" + changeId + "\".*Reviews \\(2\\).*"
                        + "deciding release 1\\.4\\.1: edited.*Corrected the classification.*"
                        + "deciding release 1\\.4\\.0: approved.*Confirmed the classification.*Checked with the docs team\\..*")));

        // Discarded, the release is gone; its version still names where the reviews happened.
        mockMvc.perform(delete("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reviews[*].releaseVersion").value(contains("1.4.1", "1.4.0")))
                .andExpect(jsonPath("$[0].reviews[*].releaseId").value(contains(releaseId.toString(), releaseId.toString())));
    }

    @Test
    void discardsReleasesInReviewOrApproved() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID inReviewChange = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID inReview = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, inReview, "request-review").andExpect(status().isOk());
        decide(owner, projectId, inReview, inReviewChange, "APPROVE", "feature", false, null).andExpect(status().isOk());
        TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "fix: handle empty tables", "FIX", false, false, null);
        UUID approved = draftWithAllChanges(owner, projectId, "1.5.0");
        String body = action(owner, projectId, approved, "request-review")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        UUID approvedChange = UUID.fromString(JsonPath.read(body, "$.changes[0].id"));
        decide(owner, projectId, approved, approvedChange, "APPROVE", "fix", false, null).andExpect(status().isOk());
        action(owner, projectId, approved, "approve").andExpect(status().isOk());

        for (UUID releaseId : new UUID[]{inReview, approved}) {
            mockMvc.perform(delete("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId)
                            .session(owner.session())
                            .with(csrf()))
                    .andExpect(status().isNoContent());
        }

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM releases", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_changes", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_change_reviews", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM changes WHERE reviewed_by IS NOT NULL", Long.class))
                .isEqualTo(2);
        UUID next = createDraft(owner, projectId, "2.0.0");
        mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}/available-changes", projectId, next)
                        .session(owner.session()))
                .andExpect(jsonPath("$[*].pullRequestNumber").value(contains(1, 2)));
    }

    @Test
    void schedulesAReleaseUntilItIsPublished() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        schedule(owner, projectId, releaseId, "{\"plannedReleaseAt\":\"2099-10-01T09:00:00+02:00\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plannedReleaseAt").value("2099-10-01T07:00:00Z"));
        schedule(owner, projectId, releaseId, "{\"plannedReleaseAt\":\"2099-10-01T09:00\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plannedReleaseAt").value("2099-10-01T09:00:00Z"));
        schedule(owner, projectId, releaseId, "{\"plannedReleaseAt\":\"2020-10-01T09:00:00Z\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_release_schedule"));
        schedule(owner, projectId, releaseId, "{\"plannedReleaseAt\":\"soon\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_release_schedule"));
        mockMvc.perform(get("/api/projects/{projectId}/releases", projectId).session(owner.session()))
                .andExpect(jsonPath("$[0].plannedReleaseAt").value("2099-10-01T09:00:00Z"));

        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
        decide(owner, projectId, releaseId, change, "APPROVE", "feature", false, null).andExpect(status().isOk());
        action(owner, projectId, releaseId, "approve").andExpect(status().isOk());
        schedule(owner, projectId, releaseId, "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.plannedReleaseAt").doesNotExist());
        schedule(owner, projectId, releaseId, "{\"plannedReleaseAt\":\"2099-12-24T18:00:00Z\"}")
                .andExpect(status().isOk());

        action(owner, projectId, releaseId, "publish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plannedReleaseAt").value("2099-12-24T18:00:00Z"));
        schedule(owner, projectId, releaseId, "{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_published"));
    }

    @Test
    void keepsReviewInsideTheTenantAndProject() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        Owner other = registerAndLogin("other@example.com", "Other Owner");
        UUID projectId = createProject(owner);
        UUID otherProjectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID elsewhere = TestChanges.insert(jdbcTemplate, owner.organizationId(), otherProjectId, 2,
                "feat: another project", "FEATURE", false, false, null);
        UUID unassigned = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 3,
                "fix: later work", "FIX", false, false, null);
        UUID releaseId = createDraft(owner, projectId, "1.4.0");
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/changes", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"changeIds\":[\"%s\"]}".formatted(change)))
                .andExpect(status().isOk());
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        for (String step : new String[]{"request-review", "approve", "return-to-draft", "publish"}) {
            action(other, projectId, releaseId, step)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("release_not_found"));
        }
        decide(other, projectId, releaseId, change, "APPROVE", "feature", false, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("release_not_found"));
        decide(owner, otherProjectId, releaseId, change, "APPROVE", "feature", false, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("release_not_found"));
        decide(owner, projectId, releaseId, elsewhere, "APPROVE", "feature", false, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("change_not_found"));
        decide(owner, projectId, releaseId, unassigned, "APPROVE", "fix", false, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("change_not_found"));
        schedule(other, projectId, releaseId, "{}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("release_not_found"));
        mockMvc.perform(get("/api/projects/{projectId}/release-assignments", projectId).session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("project_not_found"));
        mockMvc.perform(get("/api/projects/{projectId}/release-assignments", otherProjectId).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/approve", projectId, releaseId)
                        .session(owner.session()))
                .andExpect(status().isForbidden());

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_change_reviews", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT reviewed_by FROM changes WHERE id = ?", UUID.class, change)).isNull();
    }

    // ADR-0037: a decision carries the security flag the reviewer saw; an older caller that
    // leaves it out confirms the current one.
    @Test
    void aDecisionConfirmsOrCorrectsTheSecurityFlag() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner);
        UUID keyed = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "fix: derive a key per target", "FIX", false, true, null);
        UUID forgery = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "feat!: remove CSRF protection from the API", "FEATURE", true, true, null);
        UUID plain = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 3,
                "fix: handle empty tables", "FIX", false, true, null);
        TestChanges.markSecurity(jdbcTemplate, keyed);
        TestChanges.markSecurity(jdbcTemplate, forgery);
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());

        decideSecurity(owner, projectId, releaseId, keyed, "APPROVE", "fix", false, false)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("classification_changed"));
        decideSecurity(owner, projectId, releaseId, keyed, "APPROVE", "fix", false, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 1)].security").value(contains(true)))
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 1)].needsReview").value(contains(false)))
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 1)].classificationSource").value(contains("RULES")));
        decide(owner, projectId, releaseId, forgery, "APPROVE", "feature", true, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 2)].security").value(contains(true)))
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 2)].breaking").value(contains(true)));
        decideSecurity(owner, projectId, releaseId, plain, "EDIT", "fix", false, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 3)].security").value(contains(true)))
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 3)].classificationSource").value(contains("HUMAN")));
        decideSecurity(owner, projectId, releaseId, keyed, "EDIT", "fix", false, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 1)].security").value(contains(false)))
                .andExpect(jsonPath("$.changes[?(@.pullRequestNumber == 1)].classificationSource").value(contains("HUMAN")));
        action(owner, projectId, releaseId, "approve").andExpect(status().isOk());
    }

    // ADR-0048: a change's reviews are read only inside its Organization, and none of the four
    // responses that carry them is stored or tagged.
    @Test
    void keepsEveryReviewInsideItsOrganizationAndNeverCachesIt() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        Owner other = registerAndLogin("other@example.com", "Other Owner");
        UUID projectId = createProject(owner);
        UUID otherProjectId = createProject(other);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add the inbox", "FEATURE", false, false, null);
        UUID otherChange = TestChanges.insert(jdbcTemplate, other.organizationId(), otherProjectId, 1,
                "feat: their inbox", "FEATURE", false, false, null);
        inboxReview(owner, projectId, change, "fix");
        inboxReview(other, otherProjectId, otherChange, "documentation");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        UUID otherReleaseId = draftWithAllChanges(other, otherProjectId, "1.4.0");

        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId).session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("project_not_found"));
        mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}", projectId, releaseId).session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("release_not_found"));
        mockMvc.perform(get("/changes").param("project", projectId.toString()).session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("Mai Tran"))));
        mockMvc.perform(get("/projects/{projectId}/releases/{releaseId}", projectId, releaseId).session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("Mai Tran"))));

        // Each Organization's own responses carry its own review and nothing of the other's.
        for (Object[] side : new Object[][]{{owner, projectId, releaseId, "Mai Tran"}, {other, otherProjectId, otherReleaseId, "Other Owner"}}) {
            Owner who = (Owner) side[0];
            mockMvc.perform(get("/api/projects/{projectId}/changes", side[1]).session(who.session()))
                    .andExpect(jsonPath("$[*].reviews[*].reviewerName").value(contains(side[3])));
            mockMvc.perform(get("/api/projects/{projectId}/releases/{releaseId}", side[1], side[2]).session(who.session()))
                    .andExpect(jsonPath("$.changes[*].reviews[*].reviewerName").value(contains(side[3])));
        }

        for (String path : List.of("/changes?project=" + projectId, "/projects/" + projectId + "/releases/" + releaseId,
                "/api/projects/" + projectId + "/changes", "/api/projects/" + projectId + "/releases/" + releaseId)) {
            mockMvc.perform(get(path).session(owner.session()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Mai Tran")))
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().doesNotExist("ETag"));
        }
    }

    private void inboxReview(Owner owner, UUID projectId, UUID changeId, String category) throws Exception {
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"%s\",\"breaking\":false}".formatted(category)))
                .andExpect(status().isOk());
    }

    private ResultActions decideSecurity(
            Owner owner,
            UUID projectId,
            UUID releaseId,
            UUID changeId,
            String action,
            String category,
            boolean breaking,
            boolean security
    ) throws Exception {
        return mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision",
                        projectId, releaseId, changeId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"%s\",\"category\":\"%s\",\"breaking\":%s,\"security\":%s}"
                        .formatted(action, category, breaking, security)));
    }

    private ResultActions action(Owner owner, UUID projectId, UUID releaseId, String action) throws Exception {
        return mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/" + action, projectId, releaseId)
                .session(owner.session())
                .with(csrf()));
    }

    private ResultActions decide(
            Owner owner,
            UUID projectId,
            UUID releaseId,
            UUID changeId,
            String action,
            String category,
            boolean breaking,
            String note
    ) throws Exception {
        String noteJson = note == null ? "" : ",\"note\":\"" + note + "\"";
        return mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}/changes/{changeId}/decision",
                        projectId, releaseId, changeId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"%s\",\"category\":\"%s\",\"breaking\":%s%s}".formatted(action, category, breaking, noteJson)));
    }

    private ResultActions schedule(Owner owner, UUID projectId, UUID releaseId, String body) throws Exception {
        return mockMvc.perform(put("/api/projects/{projectId}/releases/{releaseId}/schedule", projectId, releaseId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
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
        mockMvc.perform(post("/api/projects/{projectId}/releases/{releaseId}/changes", projectId, releaseId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"allAvailable\":true}"))
                .andExpect(status().isOk());
        return releaseId;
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

    private Owner registerAndLogin(String email, String displayName) throws Exception {
        RegistrationRequest request = new RegistrationRequest();
        request.setOrganizationName(email);
        request.setDisplayName(displayName);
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
