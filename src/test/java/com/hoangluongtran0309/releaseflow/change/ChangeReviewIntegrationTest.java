package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.category.CategoryService;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.support.TestCategories;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChangeReviewIntegrationTest extends PostgreSqlIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private ChangeRepository changeRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoSpyBean
    private CategoryService categoryService;

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        jdbcTemplate.update("DELETE FROM change_processing_jobs");
        jdbcTemplate.execute("TRUNCATE change_reviews");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM integration_sources");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void confirmingAnUnchangedClassificationKeepsItsSourceAndRecordsTheReviewer() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "feat(api)!: drop the v1 export", List.of());

        review(owner, projectId, changeId, "feature", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("FEATURE"))
                .andExpect(jsonPath("$.breaking").value(true))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.classificationSource").value("RULES"))
                .andExpect(jsonPath("$.reviewedBy").value(owner.userId().toString()))
                .andExpect(jsonPath("$.reviewerName").value("Mai Tran"))
                .andExpect(jsonPath("$.reviewedAt", notNullValue()))
                .andExpect(jsonPath("$.reasons[0]").value("Title type \"feat\""));
    }

    @Test
    void correctingAClassificationMakesTheReviewerItsSourceAndMayClearBreaking() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID breaking = seedChange(owner, projectId, 1, "fix!: rename a private helper", List.of());
        UUID unknown = seedChange(owner, projectId, 2, "Tidy the exporter", List.of());

        review(owner, projectId, breaking, "maintenance", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("MAINTENANCE"))
                .andExpect(jsonPath("$.breaking").value(false))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.classificationSource").value("HUMAN"));
        review(owner, projectId, unknown, "fix", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("FIX"))
                .andExpect(jsonPath("$.classificationSource").value("HUMAN"))
                .andExpect(jsonPath("$.aiEligible").value(false));

        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/ai-classification", projectId, unknown)
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("change_not_eligible_for_ai"));
    }

    @Test
    void anyChangeCanBeReviewedAgainAndTheLatestReviewWins() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID classified = seedChange(owner, projectId, 1, "feat: add the inbox", List.of());

        review(owner, projectId, classified, "documentation", false)
                .andExpect(jsonPath("$.classificationSource").value("HUMAN"));
        review(owner, projectId, classified, "feature", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("FEATURE"))
                .andExpect(jsonPath("$.breaking").value(true))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.classificationSource").value("HUMAN"));

        assertThat(changeRepository.findById(classified).orElseThrow().getReviewedAt()).isNotNull();
    }

    // ADR-0048: every review is kept, newest first, with who, when, where, and what it recorded.
    @Test
    void keepsEveryReviewOfAChangeNewestFirst() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "feat: add the inbox", List.of());

        review(owner, projectId, changeId, "feature", false)
                .andExpect(status().isOk())
                // A write answers without the history; the list carries it.
                .andExpect(jsonPath("$.reviews").doesNotExist());
        review(owner, projectId, changeId, "documentation", true).andExpect(status().isOk());

        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reviews.length()").value(2))
                .andExpect(jsonPath("$[0].reviews[0].origin").value("INBOX"))
                .andExpect(jsonPath("$[0].reviews[0].reviewerId").value(owner.userId().toString()))
                .andExpect(jsonPath("$[0].reviews[0].reviewerName").value("Mai Tran"))
                .andExpect(jsonPath("$[0].reviews[0].reviewedAt", notNullValue()))
                .andExpect(jsonPath("$[0].reviews[0].category.code").value("DOCUMENTATION"))
                .andExpect(jsonPath("$[0].reviews[0].category.displayName").value("Documentation"))
                .andExpect(jsonPath("$[0].reviews[0].breaking").value(true))
                .andExpect(jsonPath("$[0].reviews[0].security").value(false))
                .andExpect(jsonPath("$[0].reviews[0].corrected").value(true))
                .andExpect(jsonPath("$[0].reviews[0].releaseId").doesNotExist())
                .andExpect(jsonPath("$[0].reviews[0].releaseVersion").doesNotExist())
                .andExpect(jsonPath("$[0].reviews[0].decision").doesNotExist())
                .andExpect(jsonPath("$[0].reviews[0].note").doesNotExist())
                .andExpect(jsonPath("$[0].reviews[0].foldedChangeId").doesNotExist())
                .andExpect(jsonPath("$[0].reviews[1].category.code").value("FEATURE"))
                .andExpect(jsonPath("$[0].reviews[1].breaking").value(false))
                .andExpect(jsonPath("$[0].reviews[1].corrected").value(false));

        // The change names its latest review, which is the newest row.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT c.reviewed_at = (SELECT max(r.reviewed_at) FROM change_reviews r WHERE r.change_id = c.id)
                FROM changes c WHERE c.id = ?
                """, Boolean.class, changeId)).isTrue();

        mockMvc.perform(get("/changes").session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(matchesPattern("(?s).*<details class=\"mt-2\" id=\"review-history-" + changeId + "\">.*"
                        + "Reviews \\(2\\).*Mai Tran.*in the Inbox.*Documentation.*Breaking.*Corrected the classification.*"
                        + "in the Inbox.*Feature.*Confirmed the classification.*</details>.*")));
    }

    // ADR-0048: the database keeps the history whole, whoever writes.
    @Test
    void theDatabaseKeepsTheHistoryWhole() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "feat: add the inbox", List.of());
        review(owner, projectId, changeId, "feature", false).andExpect(status().isOk());

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE change_reviews SET reviewer_name = 'Someone else'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM change_reviews"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("append-only");
        // Each origin carries only its own columns.
        Owner other = registerAndLogin("other@example.com", "Other Owner");
        UUID otherProject = createProject(owner.session(), "Outbox");
        UUID elsewhere = seedChange(owner, otherProject, 2, "feat: add the outbox", List.of());
        UUID release = UUID.randomUUID();
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "INBOX", release, "1.4.0", null, null, null, false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_origin_columns");
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "INBOX", null, null, null,
                "An Inbox review takes no note.", null, false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_origin_columns");
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "RELEASE_DECISION", release, "1.4.0",
                null, null, null, false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_origin_columns");
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "RELEASE_FOLD", release, "1.4.0",
                null, "A fold takes no note.", changeId, true))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_origin_columns");
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "RELEASE_FOLD", release, "1.4.0",
                null, null, null, true))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_origin_columns");
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "RECORDED_BEFORE_HISTORY", null, null,
                null, null, null, false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_corrected_recorded");
        // A reviewer of another Organization, and a folded change of another Project, are refused.
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, other.userId(), "INBOX", null, null, null, null, null, false))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_reviewer_fk");
        assertThatThrownBy(() -> insertReview(owner, projectId, changeId, owner.userId(), "RELEASE_FOLD", release, "1.4.0",
                null, null, elsewhere, true))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("change_reviews_folded_change_fk");
        // What each origin may hold is accepted.
        assertThatCode(() -> insertReview(owner, projectId, changeId, owner.userId(), "RELEASE_DECISION", release, "1.4.0",
                "APPROVE", "Checked with the docs team.", null, false)).doesNotThrowAnyException();
        // A review written beside the service has no history row, so it never commits.
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE changes SET reviewed_at = reviewed_at + interval '1 minute' WHERE id = ?", changeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("has no history row");
        // An update that reviews nothing is not checked.
        assertThatCode(() -> jdbcTemplate.update("UPDATE changes SET title = 'feat: add the change inbox' WHERE id = ?",
                changeId)).doesNotThrowAnyException();
        // Nothing deletes a change with history; the delete fails rather than dropping it.
        jdbcTemplate.update("DELETE FROM change_processing_jobs");
        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM changes WHERE id = ?", changeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("change_reviews_change_fk");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM change_reviews WHERE origin = 'INBOX'", Long.class)).isOne();
    }

    @Test
    void rejectsInvalidReviewsAndOtherTenants() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        Owner other = registerAndLogin("other@example.com", "Other Owner");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "Tidy the exporter", List.of());

        review(owner, projectId, changeId, "unknown", false)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("invalid_change_review"));
        review(owner, projectId, changeId, "security", false)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_change_review"));
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"fix\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.errors.breaking").exists());

        review(other, projectId, changeId, "fix", false)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("change_not_found"));
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("fix", false)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("fix", false)))
                .andExpect(status().isUnauthorized());

        Change unchanged = changeRepository.findById(changeId).orElseThrow();
        assertThat(unchanged.isNeedsReview()).isTrue();
        assertThat(unchanged.getReviewedAt()).isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM change_reviews", Integer.class))
                .as("a refused review leaves no row").isZero();
    }

    @Test
    void filtersByReviewStatus() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        seedChange(owner, projectId, 1, "feat: add the inbox", List.of());
        UUID reviewed = seedChange(owner, projectId, 2, "fix!: rename config keys", List.of());
        seedChange(owner, projectId, 3, "Tidy the exporter", List.of());
        review(owner, projectId, reviewed, "fix", true).andExpect(status().isOk());

        expectNumbers(owner, projectId, "needs-review", 3);
        expectNumbers(owner, projectId, "classified", 1);
        expectNumbers(owner, projectId, "reviewed", 2);
    }

    @Test
    void reviewsFromTheInboxAndShowsWhoReviewed() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID classified = seedChange(owner, projectId, 1, "feat: add the inbox", List.of());
        UUID unknown = seedChange(owner, projectId, 2, "Tidy the exporter", List.of("breaking-change"));

        mockMvc.perform(get("/changes").session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(matchesPattern(
                        "(?s).*id=\"change-" + unknown + "\".*<p class=\"mb-2 text-sm font-semibold\">Review</p>.*"
                                + "<option value=\"\" disabled selected=\"selected\">Choose a category</option>.*"
                                + "name=\"breaking\" value=\"true\" class=\"checkbox checkbox-sm\" checked=\"checked\".*"
                                + "Confirm review.*id=\"change-" + classified + "\".*Edit classification.*"
                                + "<option value=\"FEATURE\" selected=\"selected\">Feature</option>.*")))
                .andExpect(content().string(not(containsString("<option value=\"unknown\" selected"))));

        // An unchecked checkbox sends only the form's marker, so it clears the breaking flag.
        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/review", projectId, unknown)
                        .session(owner.session())
                        .with(csrf())
                        .param("category", "maintenance")
                        .param("_breaking", "on")
                        .param("returnStatus", "needs-review"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/changes?project=" + projectId + "&status=needs-review#change-" + unknown));

        Change reviewed = changeRepository.findById(unknown).orElseThrow();
        assertThat(reviewed.getCategory()).isEqualTo(TestCategories.MAINTENANCE);
        assertThat(reviewed.isBreaking()).isFalse();
        assertThat(reviewed.isNeedsReview()).isFalse();
        assertThat(reviewed.getClassificationSource()).isEqualTo(ClassificationSource.HUMAN);

        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/review", projectId, classified)
                        .session(owner.session())
                        .with(csrf())
                        .param("category", "feature")
                        .param("breaking", "true"))
                .andExpect(status().isFound());

        assertThat(jdbcTemplate.queryForList(
                "SELECT change_id, origin FROM change_reviews ORDER BY reviewed_at"))
                .as("each review from the Inbox page adds one row naming the Inbox")
                .extracting(row -> List.of(row.get("change_id"), row.get("origin")))
                .containsExactly(List.of(unknown, "INBOX"), List.of(classified, "INBOX"));

        mockMvc.perform(get("/changes").session(owner.session()))
                .andExpect(content().string(containsString(">Reviewed</span>")))
                .andExpect(content().string(matchesPattern("(?s).*Corrected by</span>\\s*<span class=\"font-semibold\">Mai Tran</span>.*")))
                .andExpect(content().string(not(containsString(">Needs review</span>"))));

        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/review", projectId, classified)
                        .session(owner.session())
                        .with(csrf())
                        .param("category", "unknown")
                        .param("_breaking", "on"))
                .andExpect(status().isBadRequest())
                .andExpect(model().attributeHasFieldErrorCode("reviewRequest", "category", "error.invalid_change_review"))
                .andExpect(content().string(containsString("A reviewed change cannot stay Unknown.")));
    }

    // ADR-0037: a security change needs a person, and only a recorded review confirms or clears it.
    @Test
    void aSecurityChangeNeedsReviewAndOnlyAReviewConfirmsOrClearsIt() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID labelled = seedChange(owner, projectId, 1, "fix: derive a key per target", List.of("security"));
        UUID cve = seedChange(owner, projectId, 2, "fix: patch CVE-2026-1234 in the parser", List.of());
        UUID plain = seedChange(owner, projectId, 3, "fix: handle empty tables", List.of());

        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.pullRequestNumber == 1)].security").value(contains(true)))
                .andExpect(jsonPath("$[?(@.pullRequestNumber == 1)].breaking").value(contains(false)))
                .andExpect(jsonPath("$[?(@.pullRequestNumber == 1)].needsReview").value(contains(true)))
                .andExpect(jsonPath("$[?(@.pullRequestNumber == 2)].security").value(contains(true)))
                .andExpect(jsonPath("$[?(@.pullRequestNumber == 3)].security").value(contains(false)));

        // A caller written before the field confirms what the change has.
        review(owner, projectId, labelled, "fix", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.security").value(true))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.classificationSource").value("RULES"));
        reviewWithSecurity(owner, projectId, cve, "fix", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.security").value(false))
                .andExpect(jsonPath("$.classificationSource").value("HUMAN"));
        reviewWithSecurity(owner, projectId, plain, "fix", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.security").value(true))
                .andExpect(jsonPath("$.classificationSource").value("HUMAN"));
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, plain)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"fix\",\"breaking\":false,\"security\":\"maybe\"}"))
                .andExpect(status().isBadRequest());
        assertThat(changeRepository.findById(plain).orElseThrow().isSecurity()).isTrue();
    }

    @Test
    void theInboxShowsAndReviewsTheSecurityFlag() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = createProject(owner.session());
        UUID labelled = seedChange(owner, projectId, 1, "fix: derive a key per target", List.of("security"));

        mockMvc.perform(get("/changes").session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(">Security</span>")))
                .andExpect(content().string(matchesPattern("(?s).*id=\"change-" + labelled + "\".*"
                        + "name=\"security\" value=\"true\" class=\"checkbox checkbox-sm\" checked=\"checked\".*"
                        + "Security change.*")));

        // An unchecked box sends only the form's marker, so it clears the security flag.
        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/review", projectId, labelled)
                        .session(owner.session())
                        .with(csrf())
                        .param("category", "fix")
                        .param("_breaking", "on")
                        .param("_security", "on"))
                .andExpect(status().isFound());

        Change reviewed = changeRepository.findById(labelled).orElseThrow();
        assertThat(reviewed.isSecurity()).isFalse();
        assertThat(reviewed.isNeedsReview()).isFalse();
        assertThat(reviewed.getClassificationSource()).isEqualTo(ClassificationSource.HUMAN);
    }

    // ADR-0048: two reviews of one change are ordered by its lock. The second reads the change as
    // the first left it, so it confirms what the first corrected, and the change names the second.
    @Test
    void twoReviewsOfOneChangeAreOrderedByItsLock() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        Owner lan = member(owner, "lan@example.com", "Lan Nguyen");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "feat: add the export", List.of());

        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        AtomicReference<Thread> first = new AtomicReference<>();
        // The first review holds the change's lock until the test lets it go.
        Mockito.doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (Thread.currentThread() == first.get()) {
                held.countDown();
                assertThat(released.await(15, TimeUnit.SECONDS)).as("released by the test").isTrue();
            }
            return result;
        }).when(categoryService).find(any(), any());
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> mai = threads.submit(() -> {
                first.set(Thread.currentThread());
                return review(owner, projectId, changeId, "fix", false).andReturn().getResponse().getStatus();
            });
            assertThat(held.await(15, TimeUnit.SECONDS)).as("the first review holds the lock").isTrue();
            Future<Integer> second = threads.submit(() ->
                    review(lan, projectId, changeId, "fix", false).andReturn().getResponse().getStatus());
            awaitOneWaitingForALock();
            released.countDown();

            assertThat(mai.get(15, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            released.countDown();
            threads.shutdownNow();
        }

        assertThat(jdbcTemplate.queryForList(
                "SELECT reviewer_name, category, breaking, corrected FROM change_reviews WHERE change_id = ? ORDER BY reviewed_at",
                changeId))
                .extracting(row -> List.of(row.get("reviewer_name"), row.get("category"), row.get("breaking"), row.get("corrected")))
                .containsExactly(
                        List.of("Mai Tran", "FIX", false, true),
                        // Compared with what Mai left, not with the Feature it was when Lan sent it.
                        List.<Object>of("Lan Nguyen", "FIX", false, false));
        assertThat(jdbcTemplate.queryForMap("""
                SELECT c.reviewer_name, c.reviewed_at = r.reviewed_at AS newest FROM changes c
                JOIN change_reviews r ON r.change_id = c.id AND r.reviewer_name = 'Lan Nguyen' WHERE c.id = ?
                """, changeId))
                .containsEntry("reviewer_name", "Lan Nguyen").containsEntry("newest", true);
    }

    private void awaitOneWaitingForALock() throws InterruptedException {
        for (int attempt = 0; attempt < 300; attempt++) {
            Integer waiting = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'
                    """, Integer.class);
            if (waiting != null && waiting == 1) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("the second review never waited for the change's lock");
    }

    private Owner member(Owner owner, String email, String displayName) throws Exception {
        UUID memberId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at)
                VALUES (?, ?, ?, ?, ?, 'MEMBER', now())
                """, memberId, owner.organizationId(), email, passwordEncoder.encode("member-password"), displayName);
        MvcResult login = mockMvc.perform(post("/login").with(csrf()).param("email", email).param("password", "member-password"))
                .andExpect(status().isFound())
                .andReturn();
        return new Owner(owner.organizationId(), memberId, (MockHttpSession) login.getRequest().getSession(false));
    }

    private ResultActions reviewWithSecurity(Owner owner, UUID projectId, UUID changeId, String category, boolean security)
            throws Exception {
        return mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"category\":\"%s\",\"breaking\":false,\"security\":%s}".formatted(category, security)));
    }

    private void expectNumbers(Owner owner, UUID projectId, String status, Integer... numbers) throws Exception {
        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId)
                        .session(owner.session())
                        .param("status", status))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].pullRequestNumber").value(contains(numbers)));
    }

    private ResultActions review(Owner owner, UUID projectId, UUID changeId, String category, boolean breaking)
            throws Exception {
        return mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                .session(owner.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(category, breaking)));
    }

    private static String body(String category, boolean breaking) {
        return "{\"category\":\"%s\",\"breaking\":%s}".formatted(category, breaking);
    }

    // A history row written beside the service, to see what the database itself refuses.
    private void insertReview(Owner owner, UUID projectId, UUID changeId, UUID reviewerId, String origin, UUID releaseId,
                              String version, String decision, String note, UUID foldedChangeId, Boolean corrected) {
        jdbcTemplate.update("""
                INSERT INTO change_reviews (id, change_id, organization_id, project_id, reviewer_id, reviewer_name,
                    reviewed_at, origin, release_id, release_version, decision, note, folded_change_id, category,
                    category_display_name, category_group, breaking, security, corrected)
                VALUES (?, ?, ?, ?, ?, 'Mai Tran', now(), ?, ?, ?, ?, ?, ?, 'FEATURE', 'Feature', 'FEATURE', false, false, ?)
                """, UUID.randomUUID(), changeId, owner.organizationId(), projectId, reviewerId, origin, releaseId, version,
                decision, note, foldedChangeId, corrected);
    }

    private UUID seedChange(Owner owner, UUID projectId, int number, String title, List<String> labels) {
        MergedPullRequest pullRequest = new MergedPullRequest(
                Integer.toString(number),
                number,
                title,
                null,
                "mai-dev",
                labels,
                "main",
                "0123456789abcdef0123456789abcdef01234567",
                Instant.parse("2026-09-01T10:00:00Z").plusSeconds(number),
                "https://github.com/acme/releaseflow/pull/" + number
        );
        UUID id = UUID.randomUUID();
        changeRepository.saveAndFlush(ProcessedChanges.processed(id, owner.organizationId(), projectId, pullRequest));
        return id;
    }

    private UUID createProject(MockHttpSession session) throws Exception {
        return createProject(session, "ReleaseFlow");
    }

    private UUID createProject(MockHttpSession session, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(name)))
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
