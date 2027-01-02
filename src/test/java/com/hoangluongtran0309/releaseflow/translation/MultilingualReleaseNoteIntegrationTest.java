package com.hoangluongtran0309.releaseflow.translation;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.DeepLStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Release notes in English and Vietnamese, translated through a stand-in for DeepL. */
class MultilingualReleaseNoteIntegrationTest extends PostgreSqlIntegrationTest {

    private static final DeepLStub DEEPL = DeepLStub.start();
    private static final String NARRATIVES = """
            {"operator":"Watch the export queue.","contributor":"Use ExportJob.","end_user":"Download any table."}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TranslationWorker worker;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TranslationJobRepository jobs;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void deepLProperties(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.translation.provider", () -> "deepl");
        registry.add("releaseflow.deepl.api-key", () -> "deepl-test-key");
        registry.add("releaseflow.deepl.base-url", DEEPL::baseUrl);
    }

    @AfterAll
    static void stopStub() {
        DEEPL.close();
    }

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        DEEPL.reset();
        // Published releases reject DELETE by design; TRUNCATE bypasses row triggers.
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM organization_translation_settings");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void approvalWritesANoteForEveryAudienceAndLanguageAndPublishingWaitsForTheTranslations() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes.length()").value(8))
                .andExpect(jsonPath("$.notes[?(@.language == 'en')].translationStatus").value(everyItem(is("READY"))))
                .andExpect(jsonPath("$.notes[?(@.language == 'vi')].translationStatus").value(everyItem(is("PENDING"))))
                .andExpect(jsonPath("$.notes[?(@.language == 'vi')].content").value(everyItem(containsString(
                        "Tables export as CSV."))));
        assertThat(DEEPL.requests()).as("nothing is translated inside the approval").isEmpty();
        action(owner, projectId, releaseId, "publish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("translations_not_ready"));
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE releases SET status = 'PUBLISHED', published_at = now(), published_by = approved_by, "
                        + "publisher_name = approver_name WHERE id = ?", releaseId))
                .as("the database holds publication too")
                .isInstanceOf(DataIntegrityViolationException.class);
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session()))
                .andExpect(content().string(containsString("Translating 4 notes…")))
                .andExpect(content().string(containsString("disabled=\"disabled\">Publish 1.4.0</button>")))
                .andExpect(content().string(containsString("data-poll-url=\"" + releaseApi(projectId, releaseId) + "/notes\"")));

        // Finishing the translation renders the approved release's notes again without writing
        // the release's row: that listener runs in the job's transaction and never locks the
        // release, so it must never write it either (#119).
        String releaseRow = releaseRowVersion(releaseId);
        assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        assertThat(releaseRowVersion(releaseId)).as("the release's row is not written").isEqualTo(releaseRow);

        assertThat(DEEPL.requests()).singleElement().satisfies(request -> {
            assertThat(request.sourceLanguage()).isEqualTo("EN");
            assertThat(request.targetLanguage()).isEqualTo("VI");
            // In the order of their keys, so a run sends what the run before it sent.
            assertThat(request.texts()).containsExactly("Use ExportJob.", "Download any table.",
                    "Watch the export queue.", "Streams rows.", "Tables export as CSV.", "Users asked.");
        });
        String notes = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[*].translationStatus").value(everyItem(is("READY"))))
                .andReturn().getResponse().getContentAsString();
        List<String> operatorVi = JsonPath.read(notes, "$[?(@.audienceCode == 'operator' && @.language == 'vi')].content");
        assertThat(operatorVi.getFirst())
                .startsWith("# Bản phát hành 1.4.0")
                .contains("- **[VI] (dịch) Tables export as CSV.** ([#1](https://github.com/acme/releaseflow/pull/1)) — [VI] (dịch) Watch the export queue.")
                .contains("  - Lý do: [VI] (dịch) Users asked.")
                .contains("  - Chi tiết: [VI] (dịch) Streams rows.");
        List<String> operatorEn = JsonPath.read(notes, "$[?(@.audienceCode == 'operator' && @.language == 'en')].content");
        assertThat(operatorEn.getFirst()).contains("- **Tables export as CSV.**").contains("  - Why: Users asked.");

        action(owner, projectId, releaseId, "publish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    @Test
    void theReleasesOwnSummaryIsTranslatedLikeItsChanges() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0", "Exports and clearer config.");

        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[?(@.language == 'vi')].translationStatus").value(everyItem(is("PENDING"))))
                // Until it is translated, a note shows the summary as it was written.
                .andExpect(jsonPath("$.notes[?(@.language == 'vi')].content").value(everyItem(containsString(
                        "Exports and clearer config."))));
        assertThat(DEEPL.requests()).as("approval only records the jobs").isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM translation_jobs WHERE release_id = ? AND change_id IS NULL", Long.class, releaseId
        )).isOne();

        while (worker.processOne()) {
            // The change's job and the release's.
        }

        assertThat(DEEPL.translatedTexts()).contains("Exports and clearer config.");
        String notes = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[*].translationStatus").value(everyItem(is("READY"))))
                .andReturn().getResponse().getContentAsString();
        List<String> vietnamese = JsonPath.read(notes, "$[?(@.language == 'vi')].content");
        // A summary is untrusted text in Markdown, so the stand-in's brackets are escaped.
        assertThat(vietnamese).hasSize(4).allSatisfy(content -> assertThat(content)
                .startsWith("# Bản phát hành 1.4.0\n\n\\[VI\\] (dịch) Exports and clearer config.\n"));
        List<String> english = JsonPath.read(notes, "$[?(@.language == 'en')].content");
        assertThat(english).allSatisfy(content -> assertThat(content)
                .contains("Exports and clearer config.").doesNotContain("[VI]"));
        // What the person wrote stays theirs.
        assertThat(jdbcTemplate.queryForObject("SELECT summary FROM releases WHERE id = ?", String.class, releaseId))
                .isEqualTo("Exports and clearer config.");

        action(owner, projectId, releaseId, "publish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    @Test
    void anUnchangedSummaryIsTranslatedOnceAndTheCacheServesRepeatedTexts() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        summarizedChange(owner, projectId, 2, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);

        // A second transaction cannot yet see RUNNING. It must still skip the pair.
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            TranslationJob firstClaim = jobs.lockNextDue(Instant.now()).orElseThrow();
            firstClaim.claim(Instant.now());
            jobs.flush();
            assertThat(CompletableFuture.supplyAsync(worker::processOne).orTimeout(10, TimeUnit.SECONDS).join())
                    .as("overlapping claim transactions cannot both send").isFalse();
            transaction.setRollbackOnly();
        });

        CompletableFuture<Void> received = new CompletableFuture<>();
        CompletableFuture<Void> respond = new CompletableFuture<>();
        DEEPL.beforeTranslation(() -> {
            received.complete(null);
            respond.orTimeout(10, TimeUnit.SECONDS).join();
        });
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(worker::processOne);
        try {
            received.get(10, TimeUnit.SECONDS);
            assertThat(worker.processOne()).as("a second worker waits for the pair's cached answer").isFalse();
        } finally {
            respond.complete(null);
            assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        assertThat(DEEPL.requests()).as("the second change's texts all came from the cache").hasSize(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM translation_jobs WHERE status = 'SUCCEEDED'", Long.class))
                .isEqualTo(2);

        action(owner, projectId, releaseId, "return-to-draft").andExpect(status().isOk());
        approve(owner, projectId, releaseId)
                .andExpect(jsonPath("$.notes[*].translationStatus").value(everyItem(is("READY"))));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM translation_jobs", Long.class)).isEqualTo(2);
        assertThat(worker.processOne()).isFalse();
        assertThat(DEEPL.requests()).hasSize(1);
    }

    @Test
    void theProjectsContextReachesDeepLAndAnEditTranslatesAgainAtTheNextApproval() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "The whole console is in Vietnamese.");
        String context = "The console is the web UI. The CLI stays English by design.";
        mockMvc.perform(put("/api/projects/{projectId}/context", projectId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"context\":\"%s\"}".formatted(context)))
                .andExpect(status().isOk());
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);

        assertThat(worker.processOne()).isTrue();
        assertThat(DEEPL.requests()).singleElement().satisfies(request -> assertThat(request.context()).isEqualTo(context));
        assertThat(jdbcTemplate.queryForObject("SELECT context FROM translation_jobs", String.class)).isEqualTo(context);

        // Returning to draft and approving again sends nothing while the context is the same...
        action(owner, projectId, releaseId, "return-to-draft").andExpect(status().isOk());
        approve(owner, projectId, releaseId);
        assertThat(worker.processOne()).isFalse();

        // ...and translates again once it changed, since the cache is kept per context.
        mockMvc.perform(put("/api/projects/{projectId}/context", projectId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"context\":\"\"}"))
                .andExpect(status().isOk());
        action(owner, projectId, releaseId, "return-to-draft").andExpect(status().isOk());
        approve(owner, projectId, releaseId);
        assertThat(worker.processOne()).isTrue();
        assertThat(DEEPL.requests()).hasSize(2);
        assertThat(DEEPL.requests().getLast().context()).isNull();
    }

    @Test
    void anEditedSummaryIsTranslatedAgain() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID change = summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);
        worker.processOne();

        mockMvc.perform(put(releaseApi(projectId, releaseId) + "/changes/{changeId}/summary", change)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"whatChanged":"Tables and charts export as CSV.","whyChanged":"Users asked.",
                                 "technicalDetail":"","migrationStep":"","narratives":{}}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes[?(@.language == 'vi')].translationStatus").value(everyItem(is("PENDING"))));

        assertThat(worker.processOne()).isTrue();
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[*].translationStatus").value(everyItem(is("READY"))))
                .andExpect(jsonPath("$[?(@.language == 'vi')].content").value(everyItem(containsString(
                        "[VI] (dịch) Tables and charts export as CSV."))));
        assertThat(DEEPL.requests()).hasSize(2);
        assertThat(DEEPL.requests().getLast().texts()).containsExactly("Tables and charts export as CSV.");
    }

    @Test
    void failedTranslationsAreRetriedByHand() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);

        DEEPL.fail(503, TranslationWorker.MAX_ATTEMPTS);
        for (int attempt = 1; attempt <= TranslationWorker.MAX_ATTEMPTS; attempt++) {
            makeDue();
            assertThat(worker.processOne()).isTrue();
        }
        assertThat(jdbcTemplate.queryForMap("SELECT status, attempts, last_error FROM translation_jobs"))
                .containsEntry("status", "FAILED")
                .containsEntry("attempts", TranslationWorker.MAX_ATTEMPTS)
                .containsEntry("last_error", TranslationException.UNAVAILABLE);
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[?(@.language == 'vi')].translationStatus").value(everyItem(is("FAILED"))));
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session()))
                .andExpect(content().string(containsString("4 notes could not be translated.")))
                .andExpect(content().string(containsString("Retry translations")));
        action(owner, projectId, releaseId, "publish").andExpect(status().isConflict());

        mockMvc.perform(post(releasePage(projectId, releaseId) + "/translations/retry").session(owner.session()).with(csrf()))
                .andExpect(redirectedUrl(releasePage(projectId, releaseId) + "#release-notes"));
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[?(@.language == 'vi')].translationStatus").value(everyItem(is("PENDING"))));
        assertThat(worker.processOne()).isTrue();
        action(owner, projectId, releaseId, "publish").andExpect(status().isOk());
    }

    @Test
    void aRejectedTranslationFailsAtOnceAndAnEditedNoteIsReady() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);

        DEEPL.fail(456, 1);
        assertThat(worker.processOne()).isTrue();
        assertThat(jdbcTemplate.queryForMap("SELECT status, attempts FROM translation_jobs"))
                .containsEntry("status", "FAILED")
                .containsEntry("attempts", 1);
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/translations/retry").session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        DEEPL.fail(456, 1);
        assertThat(worker.processOne()).isTrue();

        String notes = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andReturn().getResponse().getContentAsString();
        List<String> failed = JsonPath.read(notes, "$[?(@.translationStatus == 'FAILED')].id");
        assertThat(failed).hasSize(4);
        for (String noteId : failed) {
            mockMvc.perform(put(releaseApi(projectId, releaseId) + "/notes/{noteId}", noteId)
                            .session(owner.session())
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"content\":\"# Bản phát hành 1.4.0\\n\\nXuất bảng dưới dạng CSV.\\n\"}"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(jsonPath("$[*].translationStatus").value(everyItem(is("READY"))));
        action(owner, projectId, releaseId, "publish").andExpect(status().isOk());
    }

    @Test
    void retryingIsOnlyForAnApprovedRelease() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");

        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/translations/retry").session(owner.session()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_status_conflict"));
        mockMvc.perform(post(releaseApi(projectId, UUID.randomUUID()) + "/translations/retry").session(owner.session())
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void theTranslationTablesKeepTheirInvariants() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID change = summarizedChange(owner, projectId, 1, "Tables export as CSV.");
        UUID releaseId = draftWithAllChanges(owner, projectId, "1.4.0");
        approve(owner, projectId, releaseId);

        UUID job = jdbcTemplate.queryForObject("SELECT id FROM translation_jobs", UUID.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO translation_jobs (id, organization_id, project_id, change_id, source_language, target_language, "
                        + "input_hash, input, status, attempts, next_attempt_at, created_at) "
                        + "SELECT gen_random_uuid(), organization_id, project_id, change_id, source_language, target_language, "
                        + "input_hash, input, 'PENDING', 0, now(), now() FROM translation_jobs WHERE id = ?", job))
                .as("one job per change, language, and input")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE translation_jobs SET status = 'SUCCEEDED' WHERE id = ?", job))
                .as("a succeeded job has its output")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE release_audience_notes SET translation_status = 'DONE' WHERE release_id = ?", releaseId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO organization_translation_settings (organization_id, target_languages, updated_by, updater_name, "
                        + "updated_at) VALUES (?, '[]', ?, 'Mai', now())", UUID.randomUUID(), owner.userId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE organization_translation_settings SET target_languages = '[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]'"))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE translation_jobs SET release_id = ? WHERE id = ?", releaseId, job))
                .as("a job translates a change or a release, never both")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE translation_jobs SET change_id = NULL WHERE id = ?", job))
                .as("and never neither")
                .isInstanceOf(DataIntegrityViolationException.class);

        // A change takes its jobs with it.
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("""
                INSERT INTO translation_jobs (id, organization_id, project_id, change_id, source_language, target_language,
                    input_hash, input, status, attempts, next_attempt_at, created_at)
                SELECT gen_random_uuid(), organization_id, project_id, id, 'en', 'vi', 'hash', '{}', 'PENDING', 0, now(), now()
                FROM changes WHERE id = ?
                """, change);
        jdbcTemplate.update("DELETE FROM changes WHERE id = ?", change);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM translation_jobs", Long.class)).isZero();
    }

    private void makeDue() {
        jdbcTemplate.update("UPDATE translation_jobs SET next_attempt_at = now() - interval '1 second' WHERE status = 'PENDING'");
    }

    private UUID summarizedChange(Owner owner, UUID projectId, int number, String whatChanged) {
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, number,
                "feat: add export " + number, "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, whatChanged, NARRATIVES);
        return change;
    }

    private ResultActions action(Owner owner, UUID projectId, UUID releaseId, String action) throws Exception {
        return mockMvc.perform(post(releaseApi(projectId, releaseId) + "/" + action).session(owner.session()).with(csrf()));
    }

    // Asks for review, approves every change as shown, then approves the release.
    private ResultActions approve(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        action(owner, projectId, releaseId, "request-review").andExpect(status().isOk());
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
        return action(owner, projectId, releaseId, "approve")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    private UUID draftWithAllChanges(Owner owner, UUID projectId, String version) throws Exception {
        return draftWithAllChanges(owner, projectId, version, null);
    }

    private UUID draftWithAllChanges(Owner owner, UUID projectId, String version, String summary) throws Exception {
        String body = mockMvc.perform(post("/api/projects/{projectId}/releases", projectId)
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(summary == null
                                ? "{\"version\":\"%s\"}".formatted(version)
                                : "{\"version\":\"%s\",\"summary\":\"%s\"}".formatted(version, summary)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID releaseId = UUID.fromString(JsonPath.read(body, "$.id"));
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/changes")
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

    private static String releaseApi(UUID projectId, UUID releaseId) {
        return "/api/projects/" + projectId + "/releases/" + releaseId;
    }

    private static String releasePage(UUID projectId, UUID releaseId) {
        return "/projects/" + projectId + "/releases/" + releaseId;
    }

    private Owner registerWithLanguages(String email, String... languages) throws Exception {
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
        Owner owner = new Owner(
                registration.organizationId(),
                registration.userId(),
                (MockHttpSession) login.getRequest().getSession(false)
        );
        mockMvc.perform(put("/api/organization/release-languages")
                        .session(owner.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetLanguages\":[\"" + String.join("\",\"", languages) + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetLanguages").value(contains((Object[]) languages)))
                .andExpect(jsonPath("$.translationEnabled").value(true));
        return owner;
    }

    private record Owner(UUID organizationId, UUID userId, MockHttpSession session) {
    }

    // PostgreSQL's xmin changes with every UPDATE of a row, and with nothing else.
    private String releaseRowVersion(UUID releaseId) {
        return jdbcTemplate.queryForObject("SELECT xmin::text FROM releases WHERE id = ?", String.class, releaseId);
    }
}
