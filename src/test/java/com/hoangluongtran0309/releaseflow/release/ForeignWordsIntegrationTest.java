package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.automation.AutomationIntegrationTestBase;
import com.hoangluongtran0309.releaseflow.support.ConfluenceStub;
import com.hoangluongtran0309.releaseflow.support.DeepLStub;
import com.hoangluongtran0309.releaseflow.support.TeamsStub;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.hoangluongtran0309.releaseflow.support.ZendeskStub;
import com.hoangluongtran0309.releaseflow.translation.TranslationQueue;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #112, ADR-0036 amended 2026-12-22: the words a Vietnamese note's translations may have left in
 * another language are listed for reviewers, on the release page, the correction preview, and the
 * authenticated API, and never anywhere else: not on a public changelog page or its feed, and not
 * in anything an Action delivers. DeepL writes "Skript" for "Scripts" and "Werkzeug" for "tooling",
 * the second in the end users' narrative only.
 */
class ForeignWordsIntegrationTest extends AutomationIntegrationTestBase {

    private static final DeepLStub DEEPL = DeepLStub.start();
    private static final String NARRATIVES = """
            {"operator":"Watch the upload queue.","contributor":"Use UploadJob.",
             "end_user":"Uploads finish with the tooling.","support":"Fewer upload tickets."}""";
    // What the list says, on any page or delivery, in either language.
    private static final List<String> LIST_WORDING = List.of("foreignWords", "foreign_words", "foreign-words",
            "Words that may not be Vietnamese", "A listed word can be right",
            "Những từ có thể không phải tiếng Việt", "Một từ được liệt kê vẫn có thể đúng");

    @Autowired
    private ApplicationContext context;

    @DynamicPropertySource
    static void translation(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.translation.provider", () -> "deepl");
        registry.add("releaseflow.deepl.api-key", () -> "deepl-test-key:fx");
        registry.add("releaseflow.deepl.base-url", DEEPL::baseUrl);
    }

    @AfterAll
    static void stopDeepL() {
        DEEPL.close();
    }

    @BeforeEach
    void reword() {
        DEEPL.reset();
        DEEPL.rewordVietnamese(Map.of("Scripts", "Skript", "tooling", "Werkzeug"));
    }

    @Test
    void reviewersSeeTheWordsOfEachVietnameseNote() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = projectWithChange(owner);
        UUID releaseId = approvedRelease(owner, projectId, "1.4.0");
        TranslationQueue.drain(context, jdbcTemplate);
        int requests = DEEPL.requests().size();

        Map<String, Map<String, Object>> notes = notes(owner, projectId, releaseId);
        assertThat(notes.get("end_user.vi").get("foreignWords")).asList().containsExactlyInAnyOrder("Skript", "Werkzeug");
        // Another audience's narrative is not this note's.
        assertThat(notes.get("operator.vi").get("foreignWords")).asList().containsExactly("Skript");
        assertThat(notes.get("end_user.en")).containsEntry("foreignWords", null);

        String noteId = notes.get("end_user.vi").get("id").toString();
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"foreign-words-" + noteId + "\"")))
                .andExpect(content().string(containsString("Words that may not be Vietnamese")))
                .andExpect(content().string(containsString("A listed word can be right, such as a loanword or a name. Nothing is changed or blocked.")))
                .andExpect(content().string(containsString(">Werkzeug<")))
                .andExpect(content().string(not(containsString(
                        "id=\"foreign-words-" + notes.get("end_user.en").get("id") + "\""))));
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session())
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi"))
                .andExpect(content().string(containsString("Những từ có thể không phải tiếng Việt")))
                .andExpect(content().string(containsString("Một từ được liệt kê vẫn có thể đúng, chẳng hạn từ mượn hoặc tên riêng. Không có gì bị thay đổi hay bị chặn.")));
        assertThat(DEEPL.requests()).as("reading the list asks DeepL nothing").hasSize(requests);

        // What a person wrote is not a translation to check.
        mockMvc.perform(put(releaseApi(projectId, releaseId) + "/notes/{noteId}", notes.get("operator.vi").get("id"))
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"# Release 1.4.0\\n\\nCác skript tải lên được thử lại.\\n\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.foreignWords").doesNotExist());
        assertThat(notes(owner, projectId, releaseId).get("operator.vi")).containsEntry("foreignWords", null);
        Object editedNote = notes(owner, projectId, releaseId).get("operator.vi").get("id");
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE release_audience_notes SET foreign_words = '{Skript}' WHERE id = ?::uuid", editedNote))
                .as("the database refuses a list on a note a person wrote")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("release_audience_notes_foreign_words_rendered");

        // Publication freezes the list with the note.
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/publish").session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        assertThat(notes(owner, projectId, releaseId).get("end_user.vi").get("foreignWords")).asList()
                .containsExactlyInAnyOrder("Skript", "Werkzeug");
        // A published release's page is the published note's page, and it lists them too.
        String contributorNoteId = notes(owner, projectId, releaseId).get("contributor.vi").get("id").toString();
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Published release")))
                .andExpect(content().string(containsString("id=\"foreign-words-" + noteId + "\"")))
                .andExpect(content().string(containsString("Words that may not be Vietnamese")))
                .andExpect(content().string(containsString(">Werkzeug<")))
                .andExpect(content().string(not(containsString(
                        "id=\"foreign-words-" + notes.get("end_user.en").get("id") + "\""))))
                .andExpect(content().string(not(containsString("id=\"foreign-words-" + editedNote + "\""))));
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session())
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi"))
                .andExpect(content().string(containsString("id=\"foreign-words-" + noteId + "\"")))
                .andExpect(content().string(containsString("Những từ có thể không phải tiếng Việt")))
                .andExpect(content().string(containsString("Một từ được liệt kê vẫn có thể đúng, chẳng hạn từ mượn hoặc tên riêng. Không có gì bị thay đổi hay bị chặn.")));

        // A rendered revision keeps the list of its own text; a revision a person wrote has none.
        review(owner, projectId, "fix");
        String preview = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/correction-preview",
                        noteId).session(owner.session()).param("origin", "RENDERED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(preview, "$.foreignWords")).containsExactlyInAnyOrder("Skript", "Werkzeug");
        correct(owner, projectId, releaseId, noteId, """
                {"origin":"RENDERED","corrects":1,"previewHash":"%s","reason":"Rendered again."}"""
                .formatted(JsonPath.<String>read(preview, "$.previewHash")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.revision").value(2));
        assertThat(revision(owner, projectId, releaseId, noteId, 2).get("foreignWords")).asList()
                .containsExactlyInAnyOrder("Skript", "Werkzeug");
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session()))
                .andExpect(content().string(containsString("Revision 2")))
                .andExpect(content().string(containsString("id=\"foreign-words-" + noteId + "\"")))
                .andExpect(content().string(containsString(">Werkzeug<")));
        correct(owner, projectId, releaseId, noteId, """
                {"corrects":2,"content":"# Release 1.4.0\\n\\nCác tập lệnh.\\n","reason":"Wording."}""")
                .andExpect(status().isCreated());
        assertThat(revision(owner, projectId, releaseId, noteId, 3)).containsEntry("foreignWords", null);
        // The page shows revision 3, which a person wrote, so it lists nothing for this note; the note
        // row keeps the list it was published with, which is no longer the revision shown.
        mockMvc.perform(get(releasePage(projectId, releaseId)).session(owner.session()))
                .andExpect(content().string(containsString("Revision 3")))
                .andExpect(content().string(not(containsString("id=\"foreign-words-" + noteId + "\""))))
                .andExpect(content().string(not(containsString(">Werkzeug<"))))
                .andExpect(content().string(containsString("id=\"foreign-words-" + contributorNoteId + "\"")));
        assertThat(jdbcTemplate.queryForObject("SELECT array_length(foreign_words, 1) FROM release_audience_notes "
                + "WHERE id = ?::uuid", Integer.class, noteId)).isEqualTo(2);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO release_note_revisions (id, note_id, release_id, organization_id, project_id, revision,
                    content, origin, reason, author_id, author_name, glossary_status, created_at, foreign_words)
                SELECT gen_random_uuid(), note_id, release_id, organization_id, project_id, 4, content, origin, reason,
                    author_id, author_name, glossary_status, now(), '{Skript}'
                FROM release_note_revisions WHERE note_id = ?::uuid AND revision = 3
                """, noteId))
                .as("the database refuses a list on a revision a person wrote")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("release_note_revisions_foreign_words_rendered");
        assertThat(revision(owner, projectId, releaseId, noteId, 1).get("foreignWords")).asList()
                .containsExactlyInAnyOrder("Skript", "Werkzeug");
        assertThat(notes(owner, projectId, releaseId).get("end_user.vi")).containsEntry("foreignWords", null);
        assertThat(DEEPL.requests()).as("rendering again asks DeepL nothing").hasSize(requests);
    }

    @Test
    void theCorrectionPreviewShowsTheListOfTheTextItMade() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = projectWithChange(owner);
        UUID releaseId = approvedRelease(owner, projectId, "1.4.0");
        TranslationQueue.drain(context, jdbcTemplate);
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/publish").session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        String noteId = notes(owner, projectId, releaseId).get("end_user.vi").get("id").toString();
        review(owner, projectId, "fix");

        String made = mockMvc.perform(post(releasePage(projectId, releaseId) + "/notes/{noteId}/correct", noteId)
                        .session(owner.session()).with(csrf())
                        .param("intent", "render"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"foreign-words\"")))
                .andExpect(content().string(containsString(">Werkzeug<")))
                .andReturn().getResponse().getContentAsString();
        String rendered = between(made, "name=\"rendered\" value=\"", "\"");
        String text = notes(owner, projectId, releaseId).get("end_user.vi").get("content").toString();
        String madeText = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/correction-preview",
                        noteId).session(owner.session()).param("origin", "RENDERED"))
                .andReturn().getResponse().getContentAsString();
        String content = JsonPath.read(madeText, "$.content");
        assertThat(content).isNotEqualTo(text);

        // Showing the difference keeps what the made text listed.
        mockMvc.perform(post(releasePage(projectId, releaseId) + "/notes/{noteId}/correct", noteId)
                        .session(owner.session()).with(csrf())
                        .param("intent", "preview")
                        .param("corrects", "1")
                        .param("content", content)
                        .param("reason", "Rendered again.")
                        .param("rendered", rendered)
                        .param("renderedForm", sha256(content))
                        .param("renderedOrigin", "RENDERED")
                        .param("missingTexts", "0")
                        .param("foreignWords", "Skript", "Werkzeug"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"foreign-words\"")))
                .andExpect(content().string(containsString(">Werkzeug<")));

        // The posted list only refills the page: a save renders the note again and stores its own.
        mockMvc.perform(post(releasePage(projectId, releaseId) + "/notes/{noteId}/correct", noteId)
                        .session(owner.session()).with(csrf())
                        .param("intent", "save")
                        .param("corrects", "1")
                        .param("content", content)
                        .param("reason", "Rendered again.")
                        .param("previewed", sha256(content))
                        .param("rendered", rendered)
                        .param("renderedForm", sha256(content))
                        .param("renderedOrigin", "RENDERED")
                        .param("missingTexts", "0")
                        .param("foreignWords", "Fälschung"))
                .andExpect(status().is3xxRedirection());
        Map<String, Object> saved = revision(owner, projectId, releaseId, noteId, 2);
        assertThat(saved).containsEntry("origin", "RENDERED");
        assertThat(saved.get("foreignWords")).asList().containsExactlyInAnyOrder("Skript", "Werkzeug");
    }

    @Test
    void theListNeverReachesAPublicPageAFeedOrADelivery() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = projectWithChange(owner);
        connectGitHubSource(owner, projectId, "releaseflow");
        UUID endUser = audienceId(owner, "end_user");
        UUID ruleId = createdRuleId(createRule(owner, """
                {"name":"Everywhere","triggerType":"RELEASE_PUBLISHED","projectId":"%1$s",
                 "actions":[
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%2$s","language":"vi"},
                  {"actionType":"SLACK","audienceId":"%2$s","language":"vi","secret":"%3$s"},
                  {"actionType":"EMAIL","audienceId":"%2$s","language":"vi","recipients":"ops@example.com"},
                  {"actionType":"MICROSOFT_TEAMS","audienceId":"%2$s","language":"vi","secret":"%4$s"},
                  {"actionType":"NOTION","audienceId":"%2$s","language":"vi","parentPageId":"%5$s",
                   "secret":"notion-integration-token"},
                  {"actionType":"CONFLUENCE","audienceId":"%2$s","language":"vi","siteUrl":"%6$s",
                   "email":"%7$s","spaceId":"42","secret":"confluence-api-token"},
                  {"actionType":"ZENDESK","audienceId":"%2$s","language":"vi","subdomain":"%8$s",
                   "clientId":"%9$s","sectionId":"%10$s","userSegmentId":null,"secret":"zendesk-client-secret"},
                  {"actionType":"GITHUB_RELEASE","audienceId":"%2$s","language":"vi"}]}
                """.formatted(projectId, endUser, slackWebhook(), TeamsStub.CALLBACK, NOTION_PARENT_PAGE,
                ConfluenceStub.SITE, CONFLUENCE_ACCOUNT, ZendeskStub.SUBDOMAIN, ZendeskStub.CLIENT_ID,
                ZendeskStub.SECTION_ID)).andExpect(status().isCreated()));
        enable(owner, ruleId).andExpect(status().isOk());
        UUID releaseId = approvedRelease(owner, projectId, "1.4.0");
        TranslationQueue.drain(context, jdbcTemplate);
        assertThat(notes(owner, projectId, releaseId).get("end_user.vi").get("foreignWords")).asList()
                .containsExactlyInAnyOrder("Skript", "Werkzeug");
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/publish").session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        deliverEverything();
        assertThat(jdbcTemplate.queryForList("SELECT status FROM automation_action_runs", String.class))
                .hasSize(8).containsOnly("SUCCEEDED");

        // Each delivery carries the note, words and all, and nothing of the list.
        Map<String, List<String>> delivered = new LinkedHashMap<>();
        delivered.put("Slack", SLACK.messages());
        delivered.put("email", SMTP.messages().stream().flatMap(message -> java.util.stream.Stream.of(
                message.part("text/plain"), message.part("text/html"))).toList());
        delivered.put("Microsoft Teams", bodies(TEAMS.requests().stream().map(TeamsStub.RecordedRequest::body).toList()));
        delivered.put("Notion", bodies(NOTION.requests().stream().map(request -> request.body()).toList()));
        delivered.put("Confluence", bodies(CONFLUENCE.requests().stream().map(request -> request.body()).toList()));
        delivered.put("Zendesk", bodies(ZENDESK.articleRequests().stream().map(request -> request.body()).toList()));
        delivered.put("GitHub Release", GITHUB.sentBodies());

        // The public changelog's pages and feed, read by anybody.
        String slug = JsonPath.read(mockMvc.perform(get("/api/organization/slug").session(owner.session()))
                .andReturn().getResponse().getContentAsString(), "$.slug");
        UUID entryId = jdbcTemplate.queryForObject("SELECT id FROM public_changelog_entries", UUID.class);
        delivered.put("public entry", List.of(publicPage("/changelog/" + slug + "/releases/" + entryId)));
        delivered.put("public feed", List.of(publicPage("/changelog/" + slug + "/rss.xml")));
        // The index lists entries without their text.
        String index = publicPage("/changelog/" + slug);
        assertThat(index).contains("/changelog/" + slug + "/releases/" + entryId);
        for (String wording : LIST_WORDING) {
            assertThat(index).as("the public changelog says nothing of the list").doesNotContain(wording);
        }

        delivered.forEach((where, bodies) -> {
            String all = String.join("\n", bodies);
            assertThat(all).as(where + " carries the note").contains("Skript", "Werkzeug");
            for (String wording : LIST_WORDING) {
                assertThat(all).as(where + " says nothing of the list").doesNotContain(wording);
            }
        });
    }

    private UUID projectWithChange(Owner owner) throws Exception {
        mockMvc.perform(put("/api/organization/release-languages")
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());
        UUID projectId = createProject(owner);
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: retry failed uploads", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, changeId, "Scripts now retry failed uploads.", NARRATIVES);
        return projectId;
    }

    // A review after publication moves the change to another section, so rendering again differs.
    private void review(Owner owner, UUID projectId, String category) throws Exception {
        UUID changeId = jdbcTemplate.queryForObject("SELECT id FROM changes WHERE project_id = ?", UUID.class, projectId);
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/review", projectId, changeId)
                        .session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"%s\",\"breaking\":false}".formatted(category)))
                .andExpect(status().isOk());
    }

    private ResultActions correct(Owner owner, UUID projectId, UUID releaseId, String noteId, String body)
            throws Exception {
        return mockMvc.perform(post(releaseApi(projectId, releaseId) + "/notes/{noteId}/revisions", noteId)
                .session(owner.session()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Map<String, Object> revision(Owner owner, UUID projectId, UUID releaseId, String noteId, int revision)
            throws Exception {
        String body = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes/{noteId}/revisions", noteId)
                        .session(owner.session()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> found = JsonPath.read(body, "$[?(@.revision == %d)]".formatted(revision));
        return found.getFirst();
    }

    // Each note by audience and language, as the API gives it.
    private Map<String, Map<String, Object>> notes(Owner owner, UUID projectId, UUID releaseId) throws Exception {
        String body = mockMvc.perform(get(releaseApi(projectId, releaseId) + "/notes").session(owner.session()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Map<String, Map<String, Object>> notes = new LinkedHashMap<>();
        for (Map<String, Object> note : JsonPath.<List<Map<String, Object>>>read(body, "$")) {
            notes.put(note.get("audienceCode") + "." + note.get("language"), note);
        }
        return notes;
    }

    private String publicPage(String path) throws Exception {
        return mockMvc.perform(get(path))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<String> bodies(List<String> bodies) {
        return new ArrayList<>(bodies.stream().filter(body -> body != null).toList());
    }

    private static String between(String text, String start, String end) {
        int from = text.indexOf(start) + start.length();
        return text.substring(from, text.indexOf(end, from));
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String releaseApi(UUID projectId, UUID releaseId) {
        return "/api/projects/" + projectId + "/releases/" + releaseId;
    }

    private static String releasePage(UUID projectId, UUID releaseId) {
        return "/projects/" + projectId + "/releases/" + releaseId;
    }
}
