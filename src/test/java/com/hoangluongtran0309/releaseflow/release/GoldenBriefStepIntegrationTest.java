package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.DeepLStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.translation.TranslationQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * A change that is brief for an audience and has a conditional migration step (#239), from a real
 * release: dbvault-cli !18. The release is approved with AI off and DeepL answered from the answers
 * it really gave, and every note, English and Vietnamese, must equal the one the dbvault workspace
 * rendered, byte for byte. The shipped end-user and operator templates print the step in a brief
 * item; {@code dba}'s, which an administrator wrote with the step inside {@code {{^brief}}}, does not.
 *
 * <p>The package in {@code golden/dbvault/1.6.0-dev-cli-18/} comes from the workspace and is never
 * edited here; see {@code golden/dbvault/README.md}.
 */
class GoldenBriefStepIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String PACKAGE = "golden/dbvault/1.6.0-dev-cli-18/";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DeepLStub DEEPL = DeepLStub.start();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext context;

    private UUID organizationId;
    private UUID projectId;
    private MockHttpSession session;
    private final List<String> failures = new ArrayList<>();

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.translation.provider", () -> "deepl");
        registry.add("releaseflow.deepl.api-key", () -> "deepl-golden-key:fx");
        registry.add("releaseflow.deepl.base-url", DEEPL::baseUrl);
    }

    @AfterAll
    static void stopStubs() {
        DEEPL.close();
    }

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        DEEPL.reset();
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, "
                + "automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, "
                + "release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        for (String table : List.of("glossary_syncs", "translation_glossaries", "glossary_kept_terms", "glossary_translations",
                "changes", "integration_sources", "projects", "organization_translation_settings", "app_users")) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void aBriefChangesConditionalStepIsPrintedAsTheWorkspaceRenderedIt() throws Exception {
        verifyManifest();
        JsonNode organization = read("inputs/organization.json");
        JsonNode release = read("inputs/releases/v1.6.0.json");
        JsonNode change = read("inputs/changes.json").path(0);
        Map<List<String>, String> answers = recordedAnswers();
        DEEPL.answerFrom(answers);

        setUp(organization);
        String path = approve(release, change, store(change, release.path("atApproval").path(0), organization.path("categories")));

        assertThat(DEEPL.translatedTexts())
                .as("the texts sent to DeepL are exactly the ones it answered for the rendered notes")
                .containsExactlyInAnyOrderElementsOf(answers.keySet().stream().map(answer -> answer.get(2)).toList());
        checkDeepLRequests(organization.path("projectContext").stringValue());
        checkAtApproval(release, JSON.readTree(send(get(path), null, 200)));
        compareNotes(release, path);
        assertThat(failures).withFailMessage(() -> String.join("\n\n", failures)).isEmpty();
    }

    // The Organization, its Project, context, glossary, languages, categories, and audiences.
    private void setUp(JsonNode organization) throws Exception {
        RegistrationRequest registration = new RegistrationRequest();
        registration.setOrganizationName(organization.path("organizationName").stringValue());
        registration.setDisplayName("dbvault Lead");
        registration.setEmail("lead@dbvault.test");
        registration.setPassword("golden-brief-step");
        registration.setOutputLanguage(organization.path("outputLanguage").stringValue());
        organizationId = registrationService.register(registration).organizationId();
        session = login("lead@dbvault.test", "golden-brief-step");
        projectId = UUID.fromString(field(send(post("/api/projects"),
                Map.of("name", organization.path("projectName").stringValue()), 201), "id"));
        send(put("/api/projects/{projectId}/context", projectId),
                Map.of("context", organization.path("projectContext").stringValue()), 200);

        JsonNode glossary = organization.path("glossary");
        send(post("/api/glossary/kept-terms"), Map.of("terms", strings(glossary.path("keptTerms"))), 201);
        for (JsonNode translation : glossary.path("translations").values()) {
            send(post("/api/glossary/translations"), Map.of(
                    "sourceLanguage", translation.path("sourceLanguage").stringValue(),
                    "targetLanguage", translation.path("targetLanguage").stringValue(),
                    "sourceTerm", translation.path("sourceTerm").stringValue(),
                    "targetTerm", translation.path("targetTerm").stringValue()), 201);
        }
        send(put("/api/organization/release-languages"),
                Map.of("targetLanguages", strings(organization.path("releaseLanguages"))), 200);

        List<String> categories = new ArrayList<>();
        for (JsonNode category : JSON.readTree(send(get("/api/categories"), null, 200)).values()) {
            categories.add(category.path("code").stringValue());
        }
        for (JsonNode category : organization.path("categories").values()) {
            if (!categories.contains(category.path("code").stringValue())) {
                send(post("/api/categories"), Map.of("code", category.path("code").stringValue(),
                        "displayName", category.path("displayName").stringValue(),
                        "group", category.path("group").stringValue()), 201);
            }
        }

        Map<String, UUID> existing = audiences();
        for (JsonNode audience : organization.path("audiences").values()) {
            String code = audience.path("code").stringValue();
            if (audience.path("preset").asBoolean()) {
                send(post("/api/audiences/{audienceId}/reset-to-preset", existing.get(code)), null, 200);
                continue;
            }
            JsonNode written = audience.path("configuration");
            UUID id = UUID.fromString(field(send(post("/api/audiences"), Map.of(
                    "code", code,
                    "displayName", written.path("displayName").stringValue(),
                    "communicationIntent", written.path("communicationIntent").stringValue(),
                    "templateBody", written.path("templates").path("main").stringValue()), 201), "id"));
            send(put("/api/audiences/{audienceId}/templates/vi", id),
                    Map.of("templateBody", written.path("templates").path("vi").stringValue()), 200);
        }
    }

    // The change as intake left it with AI off: no summary, and not flagged as security. Its GitLab
    // project is the one its own address names.
    private UUID store(JsonNode change, JsonNode atApproval, JsonNode categories) throws Exception {
        JsonNode record = change.path("record");
        String reference = change.path("reference").stringValue();
        String url = record.path("url").stringValue();
        UUID sourceId = UUID.fromString(field(send(post("/api/projects/{projectId}/sources", projectId), Map.of(
                "type", "GITLAB", "apiBaseUrl", "https://gitlab.com",
                "projectPath", url.substring("https://gitlab.com/".length(), url.indexOf("/-/")),
                "webhookAuthMode", "GITLAB_SIGNING_TOKEN"), 201), "id"));
        JsonNode category = categoryNamed(categories, record.path("category").stringValue());
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                        INSERT INTO changes
                            (id, organization_id, project_id, source_id, source_type, external_id, origin,
                             pull_request_number, title, description, author_login, labels, target_branch,
                             merge_commit_sha, merged_at, url, delivery_id, received_at,
                             category, category_display_name, category_group, breaking, security, needs_review,
                             classification_reasons, classification_source, ai_status,
                             processing_status, changed_file_status, review_triggers,
                             linked_context_status, linked_issues)
                        VALUES (?, ?, ?, ?, 'GITLAB', ?, 'WEBHOOK', ?, ?, ?, ?, ARRAY[]::text[], ?,
                                ?, ?::timestamptz, ?, ?, now(),
                                ?, ?, ?, ?, ?, true,
                                ARRAY['Title type "fix"'], 'RULES', 'NOT_REQUESTED',
                                'COMPLETED', 'UNAVAILABLE', '[]', 'COLLECTED', ?::jsonb)
                        """,
                id, organizationId, projectId, sourceId, reference, number(reference),
                record.path("title").stringValue(),
                record.path("description").stringValue(),
                record.path("authorLogin").stringValue(),
                record.path("targetBranch").stringValue(),
                record.path("mergeCommitSha").stringValue(),
                record.path("mergedAt").stringValue(),
                url,
                UUID.randomUUID(),
                category.path("code").stringValue(),
                category.path("displayName").stringValue(),
                category.path("group").stringValue(),
                record.path("breaking").asBoolean(),
                atApproval.path("securityAtReview").asBoolean(),
                record.path("linkedIssues").toString()
        );
        return id;
    }

    // Created, its summary and narratives written as the lab recorded them, decided, approved, and
    // translated from the recorded answers alone.
    private String approve(JsonNode release, JsonNode change, UUID changeId) throws Exception {
        UUID releaseId = UUID.fromString(field(send(post("/api/projects/{projectId}/releases", projectId), Map.of(
                "version", release.path("version").stringValue(),
                "summary", release.path("summary").stringValue()), 201), "id"));
        String path = "/api/projects/" + projectId + "/releases/" + releaseId;
        send(post(path + "/changes"), Map.of("changeIds", List.of(changeId)), 200);
        send(post(path + "/request-review"), null, 200);
        send(put(path + "/changes/" + changeId + "/summary"), change.path("summaryWritten"), 200);
        JsonNode decision = release.path("decisions").path(0);
        send(put(path + "/changes/" + changeId + "/decision"), Map.of(
                "action", decision.path("action").stringValue(),
                "category", decision.path("category").stringValue(),
                "breaking", decision.path("breaking").asBoolean(),
                "security", decision.path("security").asBoolean()), 200);
        send(post(path + "/approve"), null, 200);
        TranslationQueue.drain(context, jdbcTemplate);
        assertThat(DEEPL.unrecorded()).as("every text sent to DeepL has a recorded answer").isEmpty();
        return path;
    }

    // What the change carried once approved: a difference here explains a note that differs.
    private void checkAtApproval(JsonNode release, JsonNode approved) {
        assertThat(release.path("glossaries")).as("the glossary behind the notes").isEqualTo(approved.path("glossaries"));
        JsonNode expected = release.path("atApproval").path(0);
        JsonNode actual = approved.path("changes").path(0);
        for (String flag : List.of("category", "breaking", "security")) {
            assertThat(actual.path(flag)).as(flag).isEqualTo(expected.path(flag));
        }
        assertThat(actual.path("neutralSummary")).as("summary").isEqualTo(expected.path("record").path("neutralSummary"));
        for (Map.Entry<String, JsonNode> narrative : expected.path("narratives").properties()) {
            JsonNode written = actual.path("audienceNarrativeDetails").path(narrative.getKey());
            for (String part : List.of("relevance", "headline")) {
                assertThat(written.path(part)).as(narrative.getKey() + " " + part).isEqualTo(narrative.getValue().path(part));
            }
        }
    }

    private void compareNotes(JsonNode release, String path) throws Exception {
        Map<String, UUID> written = new LinkedHashMap<>();
        for (JsonNode note : JSON.readTree(send(get(path + "/notes"), null, 200)).values()) {
            assertThat(note.path("translationStatus").stringValue()).as("translation").isEqualTo("READY");
            written.put(note.path("audienceCode").stringValue() + "." + note.path("language").stringValue(),
                    UUID.fromString(note.path("id").stringValue()));
        }
        List<String> expected = new ArrayList<>();
        for (JsonNode note : release.path("notes").values()) {
            expected.add(note.path("audience").stringValue() + "." + note.path("language").stringValue());
        }
        assertThat(written).hasSize(12).containsOnlyKeys(expected);
        for (JsonNode note : release.path("notes").values()) {
            String name = note.path("audience").stringValue() + "." + note.path("language").stringValue();
            compare(name, download(path, written.get(name)), note.path("file").stringValue());
        }
    }

    // Every translation went with the Project's context and the glossary the package holds.
    private void checkDeepLRequests(String projectContext) throws IOException {
        List<String> expected = lines("deepl/glossary-en-vi.tsv");
        List<List<String>> dictionaries = new ArrayList<>();
        for (DeepLStub.RecordedRequest request : DEEPL.requests()) {
            if (request.path().startsWith("/v3/glossaries") && request.body() != null && !request.body().isBlank()) {
                JsonNode body = JSON.readTree(request.body());
                JsonNode dictionary = body.has("dictionaries") ? body.path("dictionaries").get(0) : body;
                dictionaries.add(dictionary.path("entries").stringValue().lines().filter(line -> !line.isEmpty()).toList());
            }
        }
        assertThat(dictionaries).as("the glossary dictionary sent to DeepL").isNotEmpty().allSatisfy(
                dictionary -> assertThat(dictionary).isEqualTo(expected));
        assertThat(DEEPL.translations()).as("translation requests").isNotEmpty().allSatisfy(request -> {
            assertThat(request.context()).as("DeepL's context").isEqualTo(projectContext);
            assertThat(DEEPL.glossaries()).as("the glossary named").containsKey(request.glossaryId());
        });
    }

    private byte[] download(String path, UUID noteId) throws Exception {
        return mockMvc.perform(get(path + "/notes/" + noteId + "/download").session(session))
                .andReturn().getResponse().getContentAsByteArray();
    }

    private void compare(String what, byte[] actual, String file) throws IOException {
        byte[] expected = bytes(file);
        if (!java.util.Arrays.equals(actual, expected)) {
            failures.add(what + " differs from " + file + ":\n" + GoldenReleaseNotesIntegrationTest.diff(
                    new String(expected, StandardCharsets.UTF_8), new String(actual, StandardCharsets.UTF_8)));
        }
    }

    private Map<String, UUID> audiences() throws Exception {
        Map<String, UUID> byCode = new LinkedHashMap<>();
        for (JsonNode audience : JSON.readTree(send(get("/api/audiences"), null, 200)).values()) {
            byCode.put(audience.path("code").stringValue(), UUID.fromString(audience.path("id").stringValue()));
        }
        return byCode;
    }

    private static JsonNode categoryNamed(JsonNode categories, String code) {
        for (JsonNode category : categories.values()) {
            if (category.path("code").stringValue().equals(code)) {
                return category;
            }
        }
        throw new IllegalStateException("No category " + code + " in the inputs");
    }

    // The source text, target language, and text of each answer DeepL gave the lab.
    private static Map<List<String>, String> recordedAnswers() throws IOException {
        Map<List<String>, String> answers = new LinkedHashMap<>();
        for (String line : lines("deepl/answers.jsonl")) {
            JsonNode answer = JSON.readTree(line);
            answers.put(List.of(answer.path("source_lang").stringValue(), answer.path("target_lang").stringValue(),
                    answer.path("text").stringValue()), answer.path("translation").stringValue());
        }
        return answers;
    }

    // The package is the workspace's, unchanged: a file edited here fails before anything runs.
    private static void verifyManifest() throws IOException {
        for (String line : lines("MANIFEST.sha256")) {
            String expected = line.substring(0, 64);
            String file = line.substring(64).strip().replaceFirst("^\\*", "");
            assertThat(sha256(bytes(file))).as(PACKAGE + file + " matches MANIFEST.sha256").isEqualTo(expected);
        }
    }

    private String send(MockHttpServletRequestBuilder request, Object body, int status) throws Exception {
        request.session(session).with(csrf());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        String response = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus())
                .as(result.getRequest().getMethod() + " " + result.getRequest().getRequestURI() + " answered " + response)
                .isEqualTo(status);
        return response;
    }

    private MockHttpSession login(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/login").with(csrf()).param("email", email).param("password", password))
                .andReturn();
        assertThat(login.getResponse().getStatus()).as("sign-in").isEqualTo(302);
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    // The number a person sees: !18.
    private static int number(String reference) {
        return Integer.parseInt(reference.replaceFirst("^!", ""));
    }

    private static String field(String json, String name) {
        return JSON.readTree(json).path(name).asString();
    }

    private static List<String> strings(JsonNode values) {
        List<String> strings = new ArrayList<>();
        values.values().forEach(value -> strings.add(value.stringValue()));
        return strings;
    }

    private static List<String> lines(String file) throws IOException {
        return new String(bytes(file), StandardCharsets.UTF_8).lines().filter(line -> !line.isEmpty()).toList();
    }

    private static JsonNode read(String file) throws IOException {
        return JSON.readTree(bytes(file));
    }

    private static byte[] bytes(String file) throws IOException {
        try (InputStream in = GoldenBriefStepIntegrationTest.class.getClassLoader().getResourceAsStream(PACKAGE + file)) {
            if (in == null) {
                throw new IOException("No " + PACKAGE + file + " on the test classpath");
            }
            return in.readAllBytes();
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
