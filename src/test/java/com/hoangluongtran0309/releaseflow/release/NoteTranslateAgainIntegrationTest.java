package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.DeepLStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.hoangluongtran0309.releaseflow.translation.TranslationQueue;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ADR-0046, amended 2026-12-13: a published note translated again reads each text it uses under
 * today's Project context and glossary. With nothing changed it costs nothing; otherwise only the
 * texts with no answer go to DeepL, through the queue, at the count a person confirmed, and the
 * person then saves a translated revision from the preview.
 */
class NoteTranslateAgainIntegrationTest extends PostgreSqlIntegrationTest {

    private static final DeepLStub DEEPL = DeepLStub.start();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String NARRATIVES = """
            {"operator":"Watch the export queue.","contributor":"Use ExportJob.","end_user":"Download any table."}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, translation_cache, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM glossary_syncs");
        jdbcTemplate.update("DELETE FROM translation_glossaries");
        jdbcTemplate.update("DELETE FROM glossary_kept_terms");
        jdbcTemplate.update("DELETE FROM glossary_translations");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM organization_translation_settings");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM app_users");
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void translatesANoteAgainAfterAGlossaryChangeAtTheCountAPersonConfirmed() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        String published = noteContent(owner, projectId, releaseId, noteId);
        DEEPL.reset();

        // Nothing changed since publication: every text is answered from the cache, for nothing.
        preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.origin").value("TRANSLATED"))
                .andExpect(jsonPath("$.content").value(published))
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.missingTexts").value(0))
                .andExpect(jsonPath("$.characters").value(0))
                .andExpect(jsonPath("$.translation").value("READY"));
        assertThat(DEEPL.requests()).isEmpty();

        // A kept translation of "export" is a new glossary version: every text of the note misses.
        glossaryTranslation(owner, "export", "xuất");
        String missing = preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("NONE"))
                .andExpect(jsonPath("$.missingTexts", greaterThan(0)))
                .andExpect(jsonPath("$.content", containsString("Tables export as CSV.")))
                .andReturn().getResponse().getContentAsString();
        int characters = JsonPath.read(missing, "$.characters");
        assertThat(characters).isEqualTo((Integer) JsonPath.read(missing, "$.missingCharacters")).isPositive();
        save(owner.session(), projectId, releaseId, noteId, 1, JsonPath.read(missing, "$.previewHash"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_render_incomplete"))
                .andExpect(jsonPath("$.detail", containsString("Choose \"Send to DeepL\" to send them")));

        // Only an administrator spends the characters, and only as many as were shown.
        MockHttpSession member = member(owner.organizationId(), "member@example.com");
        preview(member, projectId, releaseId, noteId).andExpect(status().isOk());
        translate(member, projectId, releaseId, noteId, characters).andExpect(status().isForbidden());
        translate(owner.session(), projectId, releaseId, noteId, characters - 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_translation_grown"))
                .andExpect(jsonPath("$.characters").value(characters));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM translation_jobs WHERE created_at > "
                + "(SELECT published_at FROM releases WHERE id = ?)", Integer.class, releaseId)).isZero();

        translate(owner.session(), projectId, releaseId, noteId, characters)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.characters").value(characters))
                .andExpect(jsonPath("$.translation").value("PENDING"));
        assertThat(DEEPL.translations()).as("nothing is sent inside the request").isEmpty();
        String waiting = preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.translation").value("PENDING"))
                .andExpect(jsonPath("$.characters").value(0))
                .andReturn().getResponse().getContentAsString();
        // Saving now is refused, and the detail says to wait and which button to press then.
        save(owner.session(), projectId, releaseId, noteId, 1, JsonPath.read(waiting, "$.previewHash"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_render_incomplete"))
                .andExpect(jsonPath("$.detail", containsString("still waiting for DeepL")))
                .andExpect(jsonPath("$.detail", containsString("choose \"Translate again\"")));

        drain();
        // Only this note's texts went: the operator's narrative, never another audience's.
        assertThat(DEEPL.translatedTexts()).contains("Watch the export queue.", "First summary.")
                .doesNotContain("Use ExportJob.", "Download any table.");
        assertThat(DEEPL.translatedTexts().stream().mapToInt(text -> text.codePointCount(0, text.length())).sum())
                .isEqualTo(characters);
        assertThat(DEEPL.translations()).allSatisfy(request -> assertThat(request.glossaryId()).isNotNull());

        String translated = preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.translation").value("READY"))
                .andExpect(jsonPath("$.missingTexts").value(0))
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.content", containsString("xuất")))
                .andReturn().getResponse().getContentAsString();
        // A finished translation wrote nothing: the note is still revision 1 until a person saves.
        assertThat(noteContent(owner, projectId, releaseId, noteId)).isEqualTo(published);
        save(owner.session(), projectId, releaseId, noteId, 1, JsonPath.read(translated, "$.previewHash"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.origin").value("TRANSLATED"))
                .andExpect(jsonPath("$.content").value((String) JsonPath.read(translated, "$.content")))
                .andExpect(jsonPath("$.glossaryStatus").value("APPLIED"))
                .andExpect(jsonPath("$.glossaryTextsWithoutGlossary").value(0));
        assertThat(noteContent(owner, projectId, releaseId, noteId))
                .isEqualTo((String) JsonPath.read(translated, "$.content"));
        assertThat(jdbcTemplate.queryForObject("SELECT content FROM release_audience_notes WHERE id = ?",
                String.class, noteId)).isEqualTo(published);

        // Translated again once more, it is the note it now is, and asks for nothing.
        DEEPL.reset();
        preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.corrects").value(2))
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.characters").value(0));
        assertThat(DEEPL.requests()).isEmpty();
    }

    @Test
    void aFinishedTranslationChangesNothingUntilAPersonSaves() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        String published = noteContent(owner, projectId, releaseId, noteId);
        Map<String, Object> before = jdbcTemplate.queryForMap(
                "SELECT content, translation_status, updated_at FROM release_audience_notes WHERE id = ?", noteId);
        glossaryTranslation(owner, "export", "xuất");
        int characters = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.characters");
        translate(owner.session(), projectId, releaseId, noteId, characters).andExpect(status().isAccepted());

        drain();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM translation_jobs WHERE status <> 'SUCCEEDED'",
                Integer.class)).as("every job finished").isZero();
        // onTranslationFinished ignores a published release: no note row, no revision, and every
        // reader of the note still gets revision 1.
        assertThat(jdbcTemplate.queryForMap(
                "SELECT content, translation_status, updated_at FROM release_audience_notes WHERE id = ?", noteId))
                .isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_note_revisions", Integer.class)).isZero();
        assertThat(noteContent(owner, projectId, releaseId, noteId)).isEqualTo(published);
        mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/download", noteId)
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(published));
        // The preview has the translation, ready for a person to read and save.
        preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.corrects").value(1))
                .andExpect(jsonPath("$.translation").value("READY"))
                .andExpect(jsonPath("$.changed").value(true));
    }

    @Test
    void waitsForAPendingGlossarySyncAndSendsWithTheGlossary() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        glossaryTranslation(owner, "export", "xuất");
        int characters = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.characters");
        DEEPL.reset();
        // A smaller count than the one sent goes ahead: only a count that grew is refused.
        translate(owner.session(), projectId, releaseId, noteId, characters + 10)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.characters").value(characters));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM glossary_syncs", String.class)).isEqualTo("PENDING");

        // While the pair's sync is pending, no translation job is claimed and nothing is sent.
        assertThat(TranslationQueue.translateOne(context, jdbcTemplate)).isFalse();
        assertThat(DEEPL.translations()).isEmpty();
        preview(owner.session(), projectId, releaseId, noteId).andExpect(jsonPath("$.translation").value("PENDING"));

        drain();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM glossary_syncs", String.class)).isEqualTo("SYNCED");
        assertThat(DEEPL.translations()).isNotEmpty()
                .allSatisfy(request -> assertThat(request.glossaryId()).isNotNull());
        String translated = preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString();
        save(owner.session(), projectId, releaseId, noteId, 1, JsonPath.read(translated, "$.previewHash"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.glossaryStatus").value("APPLIED"))
                .andExpect(jsonPath("$.glossaryReason").doesNotExist());
    }

    @Test
    void neverWaitsForAFailedGlossarySyncAndClaimsNoGlossaryItDidNotUse() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        glossaryTranslation(owner, "export", "xuất");
        // A new context keeps the cache from answering, and a review since publication changes
        // the note, so the revision is a real one.
        projectContext(owner, projectId, "Exports are for operators.");
        reviewAs(owner, projectId, releaseId, "fix");
        int characters = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.characters");
        DEEPL.reset();
        // DeepL refuses every glossary call until the sync gives up.
        DEEPL.fail("/v3", 503, 20);
        translate(owner.session(), projectId, releaseId, noteId, characters).andExpect(status().isAccepted());

        drain();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM glossary_syncs", String.class)).isEqualTo("FAILED");
        // The jobs asked for the new glossary version and went without it rather than wait.
        assertThat(DEEPL.translations()).isNotEmpty()
                .allSatisfy(request -> assertThat(request.glossaryId()).isNull());
        String translated = preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.translation").value("READY"))
                .andExpect(jsonPath("$.missingTexts").value(0))
                .andReturn().getResponse().getContentAsString();
        String saved = save(owner.session(), projectId, releaseId, noteId, 1, JsonPath.read(translated, "$.previewHash"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.origin").value("TRANSLATED"))
                .andExpect(jsonPath("$.glossaryStatus").value("NOT_APPLIED"))
                .andExpect(jsonPath("$.glossaryReason").value("glossary_sync_failed"))
                .andReturn().getResponse().getContentAsString();
        int texts = JsonPath.read(saved, "$.glossaryTexts");
        assertThat(texts).isPositive();
        assertThat((Integer) JsonPath.read(saved, "$.glossaryTextsWithoutGlossary")).isEqualTo(texts);
    }

    @Test
    void claimsNoGlossaryForAPairDeepLCannotUseOne() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        DEEPL.glossaryLanguages(Set.of("en", "de"));
        glossaryTranslation(owner, "export", "xuất");
        projectContext(owner, projectId, "Exports are for operators.");
        reviewAs(owner, projectId, releaseId, "fix");
        int characters = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.characters");
        translate(owner.session(), projectId, releaseId, noteId, characters).andExpect(status().isAccepted());

        drain();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM glossary_syncs", String.class))
                .isEqualTo("UNSUPPORTED");
        assertThat(DEEPL.translations()).isNotEmpty()
                .allSatisfy(request -> assertThat(request.glossaryId()).isNull());
        String translated = preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.translation").value("READY"))
                .andReturn().getResponse().getContentAsString();
        save(owner.session(), projectId, releaseId, noteId, 1, JsonPath.read(translated, "$.previewHash"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.glossaryStatus").value("NOT_APPLIED"))
                .andExpect(jsonPath("$.glossaryReason").value("unsupported_language_pair"));
    }

    @Test
    void retriesAFailedTranslationAtItsOwnCount() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        projectContext(owner, projectId, "Exports are for operators.");
        int characters = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.characters");

        // A 456 is a stop, never a retry: the job fails at once.
        DEEPL.fail("/v2/translate", 456, 10);
        translate(owner.session(), projectId, releaseId, noteId, characters).andExpect(status().isAccepted());
        drain();
        String failed = preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.translation").value("FAILED"))
                .andExpect(jsonPath("$.characters").value(characters))
                .andReturn().getResponse().getContentAsString();
        // Saving now is refused, naming the button the page shows for a failed translation.
        String previewHash = JsonPath.read(failed, "$.previewHash");
        save(owner.session(), projectId, releaseId, noteId, 1, previewHash)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_render_incomplete"))
                .andExpect(jsonPath("$.detail", containsString("Choose \"Retry the translation\"")))
                .andExpect(jsonPath("$.detail", not(containsString("Send to DeepL"))));
        save(owner.session(), projectId, releaseId, noteId, 1, previewHash, "vi")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_render_incomplete"))
                .andExpect(jsonPath("$.detail", containsString("Hãy bấm \"Thử dịch lại\"")));
        mockMvc.perform(get(correctPage(projectId, releaseId, noteId)).session(owner.session()))
                .andExpect(status().isOk());
        mockMvc.perform(post(correctPage(projectId, releaseId, noteId)).session(owner.session()).with(csrf())
                        .param("corrects", "1").param("content", "x").param("intent", "translate"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Retry the translation (" + characters + " characters)")));

        DEEPL.reset();
        mockMvc.perform(post(correctPage(projectId, releaseId, noteId)).session(owner.session()).with(csrf())
                        .param("corrects", "1").param("content", "x").param("intent", "sendTranslation")
                        .param("characters", String.valueOf(characters)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(characters + " characters were queued for DeepL.")));
        drain();
        preview(owner.session(), projectId, releaseId, noteId)
                .andExpect(jsonPath("$.translation").value("READY"))
                .andExpect(jsonPath("$.missingTexts").value(0));
    }

    @Test
    void offersTheSaveOnlyWhenThePreviewHasNoMissingText() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        UUID noteId = noteId(releaseId, "operator", "vi");
        projectContext(owner, projectId, "Exports are for operators.");
        // Reviewed again after publication, so the note rendered now differs from the one published.
        reviewAs(owner, projectId, releaseId, "fix");
        int characters = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.characters");
        DEEPL.fail("/v2/translate", 456, 10);
        translate(owner.session(), projectId, releaseId, noteId, characters).andExpect(status().isAccepted());
        drain();

        // Failed: the preview still differs from the note, but saving it would be refused.
        String page = mockMvc.perform(post(correctPage(projectId, releaseId, noteId)).session(owner.session()).with(csrf())
                        .param("corrects", "1").param("content", "x").param("intent", "translate"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("cannot be saved as translated again")))
                .andExpect(content().string(not(containsString("Save as revision 2"))))
                .andReturn().getResponse().getContentAsString();
        String made = JsonPath.read(preview(owner.session(), projectId, releaseId, noteId)
                .andReturn().getResponse().getContentAsString(), "$.content");

        // Shown again unchanged, as Show the difference sends it: still nothing to save.
        madeAgain(owner, projectId, releaseId, noteId, page, made)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Retry the translation (" + characters + " characters)")))
                .andExpect(content().string(not(containsString("Save as revision 2"))));
        // Edited, it is the person's own text, which can be saved.
        madeAgain(owner, projectId, releaseId, noteId, page, made + "\nChecked by hand.")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Save as revision 2")));

        // Once every text is translated, the translated text is offered for saving.
        DEEPL.reset();
        translate(owner.session(), projectId, releaseId, noteId, characters).andExpect(status().isAccepted());
        drain();
        mockMvc.perform(post(correctPage(projectId, releaseId, noteId)).session(owner.session()).with(csrf())
                        .param("corrects", "1").param("content", "x").param("intent", "translate"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Save as revision 2")));
    }

    @Test
    void refusesARetiredAudienceAHandWrittenNoteAndALanguageNoLongerWritten() throws Exception {
        Owner owner = registerWithLanguages("owner@example.com", "en", "vi");
        UUID projectId = createProject(owner);
        UUID releaseId = publishedRelease(owner, projectId);
        DEEPL.reset();

        UUID operator = noteId(releaseId, "operator", "vi");
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/notes/{noteId}/revisions", operator)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"corrects\":1,\"content\":\"# 1.4.0\\n\\nViết tay.\\n\",\"reason\":\"Sửa tay.\"}"))
                .andExpect(status().isCreated());
        preview(owner.session(), projectId, releaseId, operator)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_manual"));
        translate(owner.session(), projectId, releaseId, operator, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_manual"));

        UUID support = noteId(releaseId, "support", "vi");
        List<String> ids = JsonPath.read(mockMvc.perform(get("/api/audiences").session(owner.session()))
                .andReturn().getResponse().getContentAsString(), "$[?(@.code == 'support')].id");
        String audienceId = ids.getFirst();
        mockMvc.perform(post("/api/audiences/{audienceId}/retire", audienceId).session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        preview(owner.session(), projectId, releaseId, support)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("audience_retired"));

        UUID contributor = noteId(releaseId, "contributor", "vi");
        mockMvc.perform(put("/api/organization/release-languages").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetLanguages\":[\"en\"]}"))
                .andExpect(status().isOk());
        preview(owner.session(), projectId, releaseId, contributor)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_language_not_written"))
                .andExpect(jsonPath("$.detail", containsString("vi")));
        translate(owner.session(), projectId, releaseId, contributor, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("release_note_language_not_written"));
        mockMvc.perform(get(correctPage(projectId, releaseId, contributor)).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("no longer writes this note")));
        assertThat(DEEPL.translations()).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_note_revisions", Integer.class)).isOne();
    }

    private UUID publishedRelease(Owner owner, UUID projectId) throws Exception {
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: add a CSV export of every table",
                "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", NARRATIVES);
        String body = mockMvc.perform(post("/api/projects/{projectId}/releases", projectId)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("version", "1.4.0", "summary", "First summary."))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID releaseId = UUID.fromString(JsonPath.read(body, "$.id"));
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/changes").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"allAvailable\":true}"))
                .andExpect(status().isOk());
        action(owner, projectId, releaseId, "request-review");
        List<Map<String, Object>> changes = JsonPath.read(mockMvc.perform(get(releaseApi(projectId, releaseId))
                .session(owner.session())).andReturn().getResponse().getContentAsString(), "$.changes");
        for (Map<String, Object> item : changes) {
            mockMvc.perform(put(releaseApi(projectId, releaseId) + "/changes/{changeId}/decision", item.get("id"))
                            .session(owner.session()).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"action\":\"APPROVE\",\"category\":\"%s\",\"breaking\":%s}".formatted(
                                    item.get("category").toString().toLowerCase(Locale.ROOT), item.get("breaking"))))
                    .andExpect(status().isOk());
        }
        action(owner, projectId, releaseId, "approve");
        drain();
        action(owner, projectId, releaseId, "publish");
        return releaseId;
    }

    private void action(Owner owner, UUID projectId, UUID releaseId, String action) throws Exception {
        MvcResult result = mockMvc.perform(post(releaseApi(projectId, releaseId) + "/" + action)
                .session(owner.session()).with(csrf())).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(200);
    }

    private void projectContext(Owner owner, UUID projectId, String text) throws Exception {
        mockMvc.perform(put("/api/projects/{projectId}/context", projectId).session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("context", text))))
                .andExpect(status().isOk());
    }

    // A review after publication moves the change to another section of the note.
    private void reviewAs(Owner owner, UUID projectId, UUID releaseId, String category) throws Exception {
        UUID changeId = jdbcTemplate.queryForObject("SELECT change_id FROM release_changes WHERE release_id = ?",
                UUID.class, releaseId);
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"%s\",\"breaking\":false}".formatted(category)))
                .andExpect(status().isOk());
    }

    private void glossaryTranslation(Owner owner, String source, String target) throws Exception {
        mockMvc.perform(post("/api/glossary/translations").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("sourceLanguage", "en", "targetLanguage", "vi",
                                "sourceTerm", source, "targetTerm", target))))
                .andExpect(status().isCreated());
    }

    private ResultActions preview(MockHttpSession session, UUID projectId, UUID releaseId, UUID noteId)
            throws Exception {
        return mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/correction-preview", noteId)
                .session(session).param("origin", "TRANSLATED"));
    }

    private ResultActions translate(MockHttpSession session, UUID projectId, UUID releaseId, UUID noteId,
                                    int characters) throws Exception {
        return mockMvc.perform(post(releaseApi(projectId, releaseId) + "/notes/{noteId}/translations", noteId)
                .session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"characters\":" + characters + "}"));
    }

    private ResultActions save(MockHttpSession session, UUID projectId, UUID releaseId, UUID noteId, int corrects,
                               String previewHash) throws Exception {
        return save(session, projectId, releaseId, noteId, corrects, previewHash, "en");
    }

    private ResultActions save(MockHttpSession session, UUID projectId, UUID releaseId, UUID noteId, int corrects,
                               String previewHash, String language) throws Exception {
        return mockMvc.perform(post(releaseApi(projectId, releaseId) + "/notes/{noteId}/revisions", noteId)
                .session(session).with(csrf())
                .header(HttpHeaders.ACCEPT_LANGUAGE, language)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"origin\":\"TRANSLATED\",\"corrects\":%d,\"previewHash\":\"%s\",\"reason\":\"Thuật ngữ.\"}"
                        .formatted(corrects, previewHash)));
    }

    private void drain() {
        TranslationQueue.drain(context, jdbcTemplate);
    }

    private String noteContent(Owner owner, UUID projectId, UUID releaseId, UUID noteId) throws Exception {
        String body = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andReturn().getResponse().getContentAsString();
        List<String> found = JsonPath.read(body, "$[?(@.id == '" + noteId + "')].content");
        return found.getFirst();
    }

    private UUID noteId(UUID releaseId, String audienceCode, String language) {
        return jdbcTemplate.queryForObject("SELECT id FROM release_audience_notes WHERE release_id = ? "
                + "AND audience_code = ? AND language = ?", UUID.class, releaseId, audienceCode, language);
    }

    private MockHttpSession member(UUID organizationId, String email) throws Exception {
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at)
                VALUES (?, ?, ?, (SELECT password_hash FROM app_users WHERE email = 'owner@example.com'), 'Lan', 'MEMBER', now())
                """, UUID.randomUUID(), organizationId, email);
        MvcResult login = mockMvc.perform(post("/login").with(csrf()).param("email", email)
                        .param("password", "owner-password"))
                .andExpect(status().isFound())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private UUID createProject(Owner owner) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ReleaseFlow\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private static String releaseApi(UUID projectId, UUID releaseId) {
        return "/api/projects/" + projectId + "/releases/" + releaseId;
    }

    // Posts the page's form again with its hidden fields, as the browser sends it.
    private ResultActions madeAgain(Owner owner, UUID projectId, UUID releaseId, UUID noteId, String page, String content)
            throws Exception {
        return mockMvc.perform(post(correctPage(projectId, releaseId, noteId)).session(owner.session()).with(csrf())
                .param("corrects", "1").param("content", content).param("reason", "The glossary changed.")
                .param("intent", "preview")
                .param("rendered", hidden(page, "rendered"))
                .param("renderedForm", hidden(page, "renderedForm"))
                .param("renderedOrigin", hidden(page, "renderedOrigin"))
                .param("missingTexts", hidden(page, "missingTexts"))
                .param("translation", hidden(page, "translation"))
                .param("characters", hidden(page, "characters")));
    }

    private static String hidden(String page, String name) {
        Matcher field = Pattern.compile("name=\"" + name + "\" value=\"([^\"]*)\"").matcher(page);
        assertThat(field.find()).as("the page carries %s", name).isTrue();
        return field.group(1);
    }

    private static String correctPage(UUID projectId, UUID releaseId, UUID noteId) {
        return "/projects/" + projectId + "/releases/" + releaseId + "/notes/" + noteId + "/correct";
    }

    private Owner registerWithLanguages(String email, String... languages) throws Exception {
        RegistrationRequest request = new RegistrationRequest();
        request.setOrganizationName(email);
        request.setDisplayName("Mai Tran");
        request.setEmail(email);
        request.setPassword("owner-password");
        RegistrationResult registration = registrationService.register(request);
        MvcResult login = mockMvc.perform(post("/login").with(csrf())
                        .param("email", email)
                        .param("password", "owner-password"))
                .andExpect(status().isFound())
                .andReturn();
        Owner owner = new Owner(registration.organizationId(), (MockHttpSession) login.getRequest().getSession(false));
        mockMvc.perform(put("/api/organization/release-languages").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetLanguages\":[\"" + String.join("\",\"", languages) + "\"]}"))
                .andExpect(status().isOk());
        return owner;
    }

    private record Owner(UUID organizationId, MockHttpSession session) {
    }
}
