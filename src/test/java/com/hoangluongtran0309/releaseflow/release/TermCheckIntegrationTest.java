package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.automation.AutomationIntegrationTestBase;
import com.hoangluongtran0309.releaseflow.change.AiRequestException;
import com.hoangluongtran0309.releaseflow.support.DeepLStub;
import com.hoangluongtran0309.releaseflow.support.OpenAiStub;
import com.hoangluongtran0309.releaseflow.support.SessionPrincipal;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.hoangluongtran0309.releaseflow.translation.TranslationQueue;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #112, ADR-0049 amended 2027-01-01: an administrator asks the AI which terms a release's notes
 * render in more than one way. One request is sent, only after the estimate was confirmed, and only
 * the texts the notes print are in it; the answer is evidence on the release page and in the
 * authenticated API, and nowhere else. DeepL writes "nạp lên" for "uploads" and "tải lên" for
 * "Uploads", so the operators' and the end users' texts differ.
 */
@ExtendWith(OutputCaptureExtension.class)
class TermCheckIntegrationTest extends AutomationIntegrationTestBase {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DeepLStub DEEPL = DeepLStub.start();
    private static final OpenAiStub OPENAI = OpenAiStub.start();
    private static final String NARRATIVES = """
            {"operator":"Failed uploads are retried.","contributor":"Use UploadJob.",
             "end_user":"Uploads finish by themselves.","support":"Fewer upload tickets."}""";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TermCheckWorker worker;

    @Autowired
    private TermCheckService service;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.translation.provider", () -> "deepl");
        registry.add("releaseflow.deepl.api-key", () -> "deepl-test-key:fx");
        registry.add("releaseflow.deepl.base-url", DEEPL::baseUrl);
        registry.add("releaseflow.ai.provider", () -> "openai");
        registry.add("releaseflow.ai.timeout", () -> "PT2S");
        registry.add("releaseflow.openai.base-url", OPENAI::baseUrl);
        registry.add("releaseflow.openai.api-key", () -> "sk-term-check-test");
        registry.add("releaseflow.openai.model", () -> "gpt-test");
    }

    @AfterAll
    static void stopProviders() {
        DEEPL.close();
        OPENAI.close();
    }

    @BeforeEach
    void resetProviders() {
        DEEPL.reset();
        DEEPL.rewordVietnamese(Map.of("uploads", "nạp lên", "Uploads", "Tải lên"));
        OPENAI.reset();
    }

    @Test
    void anAdministratorAsksAndReadsTheTermsTranslatedMoreThanOneWay() throws Exception {
        Scene scene = translated();
        int translations = DEEPL.requests().size();

        // Before anybody asks: what it would send, on the page and in the API, and nothing sent.
        int estimate = estimate(scene);
        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.aiProvider").value("openai"))
                .andExpect(jsonPath("$.aiModel").value("gpt-test"))
                .andExpect(jsonPath("$.maxInputTokens").value(40_000))
                .andExpect(jsonPath("$.maxOutputTokens").value(16_000))
                .andExpect(jsonPath("$.languages", hasSize(1)))
                .andExpect(jsonPath("$.languages[0].language").value("vi"))
                .andExpect(jsonPath("$.languages[0].ready").value(true))
                .andExpect(jsonPath("$.languages[0].textsByTemplateOnly").value(0))
                .andExpect(jsonPath("$.languages[0].notesNotIncluded").isEmpty())
                .andExpect(jsonPath("$.languages[0].latest").isEmpty())
                .andExpect(jsonPath("$.languages[0].result").isEmpty());
        page(scene, "en").andExpect(content().string(containsString("No check has been asked for in Vietnamese.")))
                .andExpect(content().string(containsString("Check terms (about " + estimate + " tokens)")))
                .andExpect(content().string(containsString("and the real count depends on the model")))
                .andExpect(content().string(containsString("at most 16,000")));
        page(scene, "vi").andExpect(content().string(containsString("Chưa có lần kiểm tra nào cho tiếng Việt.")))
                .andExpect(content().string(containsString("Kiểm tra thuật ngữ (khoảng " + estimate + " token)")));
        MockHttpSession member = member(scene.owner().organizationId(), "member@example.com");
        mockMvc.perform(get(releasePage(scene)).session(member))
                .andExpect(content().string(containsString("Only organization administrators can ask for a check.")))
                .andExpect(content().string(not(containsString("Check terms (about"))));
        assertThat(OPENAI.requests()).isEmpty();

        // Asking queues it; the page polls, and a second ask waits for the first.
        ask(scene, estimate).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.languages[0].latest.status").value("PENDING"))
                .andExpect(jsonPath("$.languages[0].latest.requesterName").value("Mai Tran"))
                .andExpect(jsonPath("$.languages[0].latest.outdated").value(false));
        page(scene, "en").andExpect(content().string(containsString("Checking terms in Vietnamese.")))
                .andExpect(content().string(containsString("x-data=\"termCheckPoll()\"")))
                .andExpect(content().string(not(containsString("Check terms (about"))));
        refused(ask(scene, estimate), 409, "term_check_running");

        // The first answer is empty, which says only that nothing was found.
        OPENAI.respond(200, completion("{\"terms\":[]}", 1234, 56));
        assertThat(worker.processOne()).isTrue();
        assertThat(worker.processOne()).isFalse();
        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.languages[0].latest.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.languages[0].latest.terms").isArray())
                .andExpect(jsonPath("$.languages[0].latest.terms").isEmpty())
                .andExpect(jsonPath("$.languages[0].latest.inputTokens").value(1234))
                .andExpect(jsonPath("$.languages[0].latest.outputTokens").value(56));
        page(scene, "en").andExpect(content().string(containsString("It may have missed some.")))
                .andExpect(content().string(containsString("OpenAI reported 1,234 input and 56 output tokens.")))
                .andExpect(content().string(containsString("Check again (about")));

        // One request, with the notes' texts and nothing of the Organization, Project, or release.
        assertThat(OPENAI.requests()).hasSize(1);
        JsonNode body = JSON.readTree(OPENAI.requests().getFirst().body());
        assertThat(body.path("store").booleanValue()).isFalse();
        assertThat(body.has("store")).isTrue();
        assertThat(body.path("model").stringValue()).isEqualTo("gpt-test");
        assertThat(body.path("response_format").path("json_schema").path("name").stringValue()).isEqualTo("term_check");
        JsonNode sent = sent(body);
        assertThat(sent.propertyNames()).containsExactlyInAnyOrder("source_language", "target_language", "texts");
        assertThat(sent.path("source_language").stringValue()).isEqualTo("en");
        Map<String, String> ids = new LinkedHashMap<>();
        sent.path("texts").forEach(text -> ids.put(text.path("source").stringValue(), text.path("id").stringValue()));
        // By audience code, and each note's texts by key; the release's summary comes last.
        assertThat(ids.keySet()).contains("Use UploadJob.", "Uploads finish by themselves.",
                "Failed uploads are retried.", "Fewer upload tickets.");
        assertThat(List.copyOf(ids.keySet())).last().isEqualTo("Exports and clearer config.");
        assertThat(ids.values()).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, ids.size())
                .mapToObj(number -> "t" + number).toList());

        // Another ask is another row, and its result is the one shown.
        String operators = ids.get("Failed uploads are retried.");
        String users = ids.get("Uploads finish by themselves.");
        String answer = """
                {"terms":[{"term":"uploads","forms":[{"form":"nạp lên","texts":["%s"]},{"form":"tải lên","texts":["%s","%s"]}]}]}"""
                .formatted(operators, users, operators);
        OPENAI.respond(200, completion(answer, 1234, 78));
        ask(scene, estimate).andExpect(status().isAccepted());
        worker.processOne();
        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.languages[0].latest.terms", hasSize(1)))
                .andExpect(jsonPath("$.languages[0].latest.terms[0].term").value("Uploads"))
                .andExpect(jsonPath("$.languages[0].latest.terms[0].forms[0].form").value("nạp lên"))
                .andExpect(jsonPath("$.languages[0].latest.terms[0].forms[1].form").value("Tải lên"))
                .andExpect(jsonPath("$.languages[0].latest.terms[0].forms[1].texts", hasSize(1)))
                .andExpect(jsonPath("$.languages[0].latest.texts", hasSize(2)));
        page(scene, "en").andExpect(content().string(containsString(">nạp lên<")))
                .andExpect(content().string(containsString(">Tải lên<")))
                .andExpect(content().string(containsString("1 cited text<")))
                .andExpect(content().string(containsString("not that the form translates the term")));
        page(scene, "vi").andExpect(content().string(containsString("Thuật ngữ được dịch theo nhiều cách")))
                .andExpect(content().string(containsString("1 văn bản được dẫn")));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_term_checks", Integer.class)).isEqualTo(2);

        // A term the glossary holds by then is left out, and the entry that did is named.
        mockMvc.perform(post("/api/glossary/translations").session(scene.owner().session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceLanguage\":\"en\",\"targetLanguage\":\"vi\",\"sourceTerm\":\"upload\",\"targetTerm\":\"tải lên\"}"))
                .andExpect(status().isCreated());
        ask(scene, estimate).andExpect(status().isAccepted());
        worker.processOne();
        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.languages[0].latest.terms").isEmpty())
                .andExpect(jsonPath("$.languages[0].latest.leftOut[0].term").value("Uploads"))
                .andExpect(jsonPath("$.languages[0].latest.leftOut[0].entry").value("upload"));
        page(scene, "en").andExpect(content().string(containsString("Uploads: the glossary holds upload")));

        // Publishing keeps it, and the published release's page shows it.
        publish(scene);
        page(scene, "en").andExpect(content().string(containsString("Published release")))
                .andExpect(content().string(containsString("Uploads: the glossary holds upload")))
                .andExpect(content().string(not(containsString("Made from earlier translations."))));
        assertThat(DEEPL.requests()).as("a check asks DeepL nothing").hasSize(translations);
    }

    // ADR-0049: the link names the check and two places in it, and the form is the glossary's own.
    @Test
    void aFoundTermFillsTheGlossarysFormAndNothingIsSavedUntilAPersonSavesIt() throws Exception {
        Scene scene = translated();
        String tooLong = "nạp lên ".repeat(13).strip();
        UUID check = succeeded(scene, """
                [{"term":"Uploads","forms":[{"form":"nạp lên","texts":["t1"]},{"form":"Tải lên","texts":["t2"]}]},
                 {"term":"upload job","forms":[{"form":"%s","texts":["t1"]},{"form":"tác vụ <tải>","texts":["t2"]}]}]"""
                .formatted(tooLong));

        String offered = page(scene, "en").andExpect(content().string(containsString("Add to the glossary: Uploads as Tải lên")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> links = Pattern.compile("href=\"(/glossary\\?[^\"]*)\"").matcher(offered).results()
                .map(link -> link.group(1).replace("&amp;", "&")).toList();
        String link = "/glossary?termCheck=" + check + "&term=%d&form=%d#fixed-translations";
        // The form of 103 characters is shown and not offered.
        assertThat(offered).contains(tooLong);
        assertThat(links).containsExactly(link.formatted(0, 0), link.formatted(0, 1), link.formatted(1, 1));
        page(scene, "vi").andExpect(content().string(containsString("Thêm vào bảng thuật ngữ: Uploads thành Tải lên")));

        glossary(scene.owner().session(), check.toString(), "0", "1")
                .andExpect(content().string(containsString("Filled in from a term check, and not saved yet.")))
                .andExpect(content().string(containsString("value=\"Uploads\"")))
                .andExpect(result -> assertThat(targetTerm(result)).isEqualTo("Tải lên"));
        glossary(scene.owner().session(), check.toString(), "1", "1")
                .andExpect(result -> assertThat(targetTerm(result)).isEqualTo("tác vụ <tải>"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM glossary_translations", Integer.class)).isZero();

        // A check, a place, or an offer that isn't there opens the form as it always opens.
        for (List<String> place : List.of(List.of(UUID.randomUUID().toString(), "0", "0"), List.of("no-check", "0", "0"),
                List.of(check.toString(), "2", "0"), List.of(check.toString(), "0", "2"), List.of(check.toString(), "-1", "0"),
                List.of(check.toString(), "0", "99999999999"), List.of(check.toString(), "Uploads", "tải lên"),
                List.of(check.toString(), "0", ""), List.of(check.toString(), "1", "0"))) {
            opensEmpty(glossary(scene.owner().session(), place.get(0), place.get(1), place.get(2)));
        }
        // Another Organization's administrator finds no check, and a member has neither the link nor the form.
        Owner other = registerAndLogin("other@example.com", "Linh Pham");
        opensEmpty(glossary(other.session(), check.toString(), "0", "1"));
        MockHttpSession member = member(scene.owner().organizationId(), "member@example.com");
        mockMvc.perform(get(releasePage(scene)).session(member)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tải lên")))
                .andExpect(content().string(not(containsString("/glossary?termCheck"))))
                .andExpect(content().string(not(containsString("Add to the glossary"))));
        opensEmpty(glossary(member, check.toString(), "0", "1"))
                .andExpect(content().string(not(containsString("name=\"targetTerm\""))));

        // Saving is the glossary's own, with its own check for a term it holds.
        saveTranslation(scene).andExpect(status().is3xxRedirection());
        assertThat(jdbcTemplate.queryForList("SELECT source_term || '=' || target_term FROM glossary_translations", String.class))
                .containsExactly("Uploads=Tải lên");
        saveTranslation(scene).andExpect(status().isConflict());

        // A check that found nothing, or hasn't answered, has nothing to offer.
        jdbcTemplate.update("UPDATE release_term_checks SET status = 'FAILED', failure_code = 'TIMEOUT', terms = NULL, left_out = NULL");
        opensEmpty(glossary(scene.owner().session(), check.toString(), "0", "1"));
        assertThat(OPENAI.requests()).isEmpty();
    }

    @Test
    void aNoteAPersonWroteIsNotComparedAndAnEditMakesAResultOutdated() throws Exception {
        Scene scene = translated();
        int estimate = estimate(scene);
        OPENAI.respond(200, completion("{\"terms\":[]}", 10, 2));
        ask(scene, estimate).andExpect(status().isAccepted());
        worker.processOne();

        editNote(scene, "end_user");

        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.languages[0].latest.outdated").value(true))
                .andExpect(jsonPath("$.languages[0].notesNotIncluded[0]").value("End user"));
        page(scene, "en").andExpect(content().string(containsString("The notes have changed since.")))
                .andExpect(content().string(containsString("Not compared, because a person wrote or edited them: End user.")));
        int smaller = estimate(scene);
        assertThat(smaller).isLessThan(estimate);
        ask(scene, estimate).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.languages[0].latest.estimatedTokens").value(smaller));
        worker.processOne();
        assertThat(sent(JSON.readTree(OPENAI.requests().getLast().body())).path("texts").findValuesAsString("source"))
                .doesNotContain("Uploads finish by themselves.");

        // With every note written by a person, nothing is left to compare.
        for (String audience : List.of("contributor", "operator", "support")) {
            editNote(scene, audience);
        }
        view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].textCount").value(0));
        refused(ask(scene, estimate), 409, "term_check_nothing_to_check");
        page(scene, "en").andExpect(content().string(containsString("No note in this language still uses a stored translation.")));
    }

    @Test
    void everyTextThatIsNotSentIsNamedWithItsReason(CapturedOutput output) throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = project(owner);
        UUID written = change(owner, projectId, 1, "Uploads are retried.", """
                {"operator":{"relevance":"FULL","headline":"Uploads retried","body":"Failed uploads are retried."},
                 "contributor":{"relevance":"FULL","headline":"Uploads retried","body":"Use UploadJob."},
                 "end_user":{"relevance":"FULL","headline":"Uploads retried","body":"Uploads finish."},
                 "support":{"relevance":"FULL","headline":"Uploads retried","body":"Fewer tickets."}}""");
        String none = "{\"relevance\":\"NONE\",\"headline\":\"\",\"body\":\"\"}";
        UUID nobodys = change(owner, projectId, 2, "The build is faster.",
                "{\"operator\":%1$s,\"contributor\":%1$s,\"end_user\":%1$s,\"support\":%1$s}".formatted(none));
        UUID german = change(owner, projectId, 3, "Der Export ist schneller.", "{}");
        Scene scene = new Scene(owner, projectId, approvedRelease(owner, projectId, "1.4.0"));
        TranslationQueue.drain(context, jdbcTemplate);
        jdbcTemplate.update("UPDATE changes SET content_language = 'de' WHERE id = ?", german);
        jdbcTemplate.update("DELETE FROM translation_jobs WHERE change_id IS NULL");

        assertThat(reasons(scene)).contains(
                written + " whatChanged NOT_PRINTED",
                nobodys + " whatChanged NOT_IN_A_NOTE",
                german + " whatChanged OTHER_SOURCE_LANGUAGE",
                "null releaseSummary NOT_TRANSLATED")
                .doesNotContain(written + " headline.operator NOT_PRINTED");
        String page = page(scene, "en").andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).contains("no stored translation, so the note shows it untranslated",
                "written in another language than the release&#39;s other texts", "no compared note prints it",
                "no compared note has this change", "The release&#39;s summary");
        // What is normal stays folded; what the notes show untranslated does not.
        String folded = page.substring(page.indexOf("because no compared note prints them"));
        assertThat(folded.substring(0, folded.indexOf("</details>"))).contains("no compared note prints it")
                .doesNotContain("so the note shows it untranslated", "written in another language");

        // A text its template prints is sent even when the note is not found to hold it, and that is logged.
        assertThat(output).doesNotContain("its notes were not found to hold");
        jdbcTemplate.update("UPDATE release_audience_notes SET content = replace(content, 'Fewer tickets', 'Lost words') "
                + "WHERE language = 'vi'");
        view(owner.session(), scene).andExpect(jsonPath("$.languages[1].textsByTemplateOnly").value(1));
        page(scene, "en").andExpect(content().string(not(containsString("not found to hold"))));
        OPENAI.respond(200, completion("{\"terms\":[]}", 10, 2));
        ask(scene, 40_000).andExpect(status().isAccepted());
        worker.processOne();
        assertThat(output).contains("in vi sends 1 text(s) its notes were not found to hold");
        assertThat(sent(JSON.readTree(OPENAI.requests().getLast().body())).path("texts").findValuesAsString("source"))
                .contains("Fewer tickets.");
    }

    @Test
    void anAskIsRefusedBeforeAnythingIsSent() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = project(owner);
        change(owner, projectId, 1, "Scripts now retry failed uploads.", NARRATIVES);
        UUID releaseId = approvedRelease(owner, projectId, "1.4.0");
        Scene scene = new Scene(owner, projectId, releaseId);

        refused(ask(scene, 40_000), 409, "translations_not_ready");
        page(scene, "en").andExpect(content().string(containsString("Check the terms once they are.")));
        TranslationQueue.drain(context, jdbcTemplate);
        int estimate = estimate(scene);

        // The estimate grew since it was read: the answer says what it is now.
        refused(ask(scene, estimate - 1), 409, "term_check_estimate_grown")
                .andExpect(jsonPath("$.estimatedTokens").value(estimate));
        refused(ask(owner.session(), scene, "fr", estimate), 400, "term_check_language_invalid");
        refused(ask(owner.session(), scene, "en", estimate), 400, "term_check_language_invalid");
        ask(owner.session(), scene, "", estimate).andExpect(status().isBadRequest());
        ask(owner.session(), scene, "vi", 0).andExpect(status().isBadRequest());

        // Over the deployment's cap, the page offers no button and the API refuses.
        ReflectionTestUtils.setField(service, "maxInputTokens", estimate - 1);
        try {
            refused(ask(scene, estimate), 409, "term_check_too_large")
                    .andExpect(jsonPath("$.estimatedTokens").value(estimate))
                    .andExpect(jsonPath("$.maxInputTokens").value(estimate - 1));
            page(scene, "en").andExpect(content().string(containsString("and this deployment allows")))
                    .andExpect(content().string(not(containsString("Check terms (about"))));
        } finally {
            ReflectionTestUtils.setField(service, "maxInputTokens", 40_000);
        }

        // Only an administrator asks, by URL and by service; another Organization finds nothing.
        MockHttpSession member = member(owner.organizationId(), "member@example.com");
        ask(member, scene, "vi", estimate).andExpect(status().isForbidden());
        mockMvc.perform(post(releasePage(scene) + "/term-checks").session(member).with(csrf())
                .param("language", "vi").param("estimatedTokens", "" + estimate)).andExpect(status().isForbidden());
        TermCheckRequest asked = new TermCheckRequest();
        asked.setLanguage("vi");
        asked.setEstimatedTokens(estimate);
        assertThatThrownBy(() -> service.request(SessionPrincipal.of(member), projectId, releaseId, asked))
                .isInstanceOf(AccessDeniedException.class);
        view(member, scene).andExpect(status().isOk());
        Owner other = registerAndLogin("other@example.com", "Linh Pham");
        ask(other.session(), scene, "vi", estimate).andExpect(status().isNotFound());
        view(other.session(), scene).andExpect(status().isNotFound());

        // The page refuses as the API does, with the page.
        askOnPage(scene, estimate - 1).andExpect(status().isConflict())
                .andExpect(content().string(containsString("Review the new estimate and ask again.")));
        askOnPage(scene, 0).andExpect(status().isBadRequest());

        // A release nobody approved has no translation to compare.
        change(owner, projectId, 2, "Exports are faster.", "{}");
        String draft = mockMvc.perform(post("/api/projects/{projectId}/releases", projectId).session(owner.session())
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"1.5.0\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Scene drafted = new Scene(owner, projectId, UUID.fromString(JsonPath.read(draft, "$.id")));
        refused(ask(drafted, estimate), 409, "release_status_conflict");
        view(owner.session(), drafted).andExpect(jsonPath("$.languages").isEmpty());

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_term_checks", Integer.class)).isZero();
        assertThat(OPENAI.requests()).isEmpty();

        askOnPage(scene, estimate).andExpect(status().is3xxRedirection());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM release_term_checks", String.class)).isEqualTo("PENDING");
    }

    @Test
    void twoAsksAtOnceMakeOneCheck() throws Exception {
        Scene scene = translated();
        int estimate = estimate(scene);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> asks = new ArrayList<>();
            for (int number = 0; number < 2; number++) {
                asks.add(executor.submit(() -> {
                    start.await();
                    return ask(scene, estimate).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> ask : asks) {
                statuses.add(ask.get());
            }
        }
        assertThat(statuses).containsExactlyInAnyOrder(202, 409);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM release_term_checks", Integer.class)).isEqualTo(1);
    }

    @Test
    void aCheckMayTakeFiveMinutesOrTheDeploymentsLongerLimit() {
        assertThat(TermCheckWorker.limit(Duration.ofSeconds(60))).isEqualTo(Duration.ofMinutes(5));
        assertThat(TermCheckWorker.limit(Duration.ofMinutes(8))).isEqualTo(Duration.ofMinutes(8));
    }

    // ADR-0049, amended 2027-01-02: answers differ, so people ask again, and must not lose the list by it.
    @Test
    void theNewestResultStaysUntilANewerCheckSucceeds() throws Exception {
        Scene scene = translated();
        int estimate = estimate(scene);
        UUID first = succeeded(scene, """
                [{"term":"Uploads","forms":[{"form":"Nạp lên","texts":["t1"]},{"form":"Tải lên","texts":["t2"]}]}]""");
        page(scene, "en").andExpect(content().string(containsString(">Nạp lên<")))
                .andExpect(content().string(containsString("The AI does not find every such term, and another check can find others.")))
                .andExpect(content().string(containsString("A new check replaces this list when its answer arrives.")));
        page(scene, "vi").andExpect(content().string(containsString("AI không tìm ra hết các thuật ngữ như vậy")))
                .andExpect(content().string(containsString("Khi có câu trả lời, lần kiểm tra mới sẽ thay danh sách này.")));
        mockMvc.perform(get(releasePage(scene)).session(member(scene.owner().organizationId(), "member@example.com")))
                .andExpect(content().string(containsString(">Nạp lên<")))
                .andExpect(content().string(not(containsString("A new check replaces this list"))));

        // While another check is under way.
        ask(scene, estimate).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.languages[0].latest.status").value("PENDING"))
                .andExpect(jsonPath("$.languages[0].result.id").value(first.toString()))
                .andExpect(jsonPath("$.languages[0].result.terms", hasSize(1)));
        page(scene, "en").andExpect(content().string(containsString("Checking terms in Vietnamese.")))
                .andExpect(content().string(containsString(">Nạp lên<")));

        // And when it fails: the page says so beside the list, whose links still fill in the glossary's form.
        OPENAI.respond(503, "{}");
        worker.processOne();
        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.languages[0].latest.failureCode").value("HTTP_STATUS"))
                .andExpect(jsonPath("$.languages[0].result.id").value(first.toString()));
        page(scene, "en").andExpect(content().string(containsString("OpenAI returned HTTP 503.")))
                .andExpect(content().string(containsString(">Nạp lên<")))
                .andExpect(content().string(containsString("termCheck=" + first)))
                .andExpect(content().string(containsString("A new check replaces this list when its answer arrives.")));

        // A newer success replaces it, even one that found nothing.
        OPENAI.respond(200, completion("{\"terms\":[]}", 10, 2));
        ask(scene, estimate).andExpect(status().isAccepted());
        worker.processOne();
        view(scene.owner().session(), scene)
                .andExpect(jsonPath("$.languages[0].latest.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.languages[0].result.terms").isEmpty())
                .andExpect(result -> {
                    String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
                    assertThat(JsonPath.<String>read(body, "$.languages[0].result.id"))
                            .isEqualTo(JsonPath.<String>read(body, "$.languages[0].latest.id"));
                });
        page(scene, "en").andExpect(content().string(containsString("It may have missed some.")))
                .andExpect(content().string(not(containsString(">Nạp lên<"))))
                .andExpect(content().string(not(containsString("A new check replaces this list"))));
    }

    @Test
    void aFailureIsKeptWithItsTokensAndNeverAskedAgain() throws Exception {
        Scene scene = translated();
        int estimate = estimate(scene);

        OPENAI.respond(503, "{\"error\":{\"message\":\"a provider's own words\"}}");
        failed(scene, estimate, "HTTP_STATUS").andExpect(jsonPath("$.languages[0].latest.failureHttpStatus").value(503));
        assertThat(worker.processOne()).as("nothing is asked again on its own").isFalse();
        page(scene, "en").andExpect(content().string(containsString("OpenAI returned HTTP 503.")))
                .andExpect(content().string(containsString("An administrator can ask again.")))
                .andExpect(content().string(not(containsString("a provider's own words"))));
        page(scene, "vi").andExpect(content().string(containsString("OpenAI trả về HTTP 503.")));

        OPENAI.respond(200, completion("No terms vary.", 900, 30));
        failed(scene, estimate, "INVALID").andExpect(jsonPath("$.languages[0].latest.inputTokens").value(900))
                .andExpect(jsonPath("$.languages[0].latest.outputTokens").value(30));

        ObjectNode cut = (ObjectNode) JSON.readTree(completion("{\"terms\":[", 900, 16_000));
        ((ObjectNode) cut.path("choices").get(0)).put("finish_reason", "length");
        OPENAI.respond(200, JSON.writeValueAsString(cut));
        failed(scene, estimate, "INCOMPLETE").andExpect(jsonPath("$.languages[0].latest.outputTokens").value(16_000));

        // Slower than a classification may be, and still read: a check has a limit of its own.
        OPENAI.respond(200, completion("{\"terms\":[]}", 1, 1), Duration.ofSeconds(3));
        ask(scene, estimate).andExpect(status().isAccepted());
        worker.processOne();
        view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].latest.status").value("SUCCEEDED"));
        assertThat(TermCheckWorker.failure(AiRequestException.Reason.TIMEOUT)).isEqualTo(ReleaseTermCheck.Failure.TIMEOUT);
        assertThat(OPENAI.requests()).hasSize(4);

        // The translations changed between the ask and the claim: nothing is sent.
        ask(scene, estimate).andExpect(status().isAccepted());
        editNote(scene, "end_user");
        worker.processOne();
        view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].latest.failureCode").value("TEXTS_CHANGED"));
        assertThat(OPENAI.requests()).hasSize(4);
    }

    @Test
    void aCheckWhoseWorkerStoppedEndsAsStalledAndALateAnswerIsDropped() throws Exception {
        Scene scene = translated();
        int estimate = estimate(scene);
        ask(scene, estimate).andExpect(status().isAccepted());
        OPENAI.respond(200, completion("{\"terms\":[]}", 10, 2), Duration.ofMillis(1500));
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Boolean> working = executor.submit(worker::processOne);
            while (OPENAI.requests().isEmpty()) {
                Thread.sleep(20);
            }
            // Two requests of five minutes each may be under way, when the temperature was refused.
            jdbcTemplate.update("UPDATE release_term_checks SET claimed_at = claimed_at - interval '10 minutes'");
            assertThat(worker.processOne()).isFalse();
            view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].latest.status").value("RUNNING"));
            // Another instance finds the claim too old while the answer is on its way.
            jdbcTemplate.update("UPDATE release_term_checks SET claimed_at = claimed_at - interval '2 minutes'");
            assertThat(worker.processOne()).isFalse();
            view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].latest.failureCode").value("STALLED"));
            assertThat(working.get()).isTrue();
        }
        view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].latest.status").value("FAILED"))
                .andExpect(jsonPath("$.languages[0].latest.terms").isEmpty());
        page(scene, "en").andExpect(content().string(containsString("It may have been billed.")));
        assertThat(OPENAI.requests()).hasSize(1);
    }

    @Test
    void theResultNeverReachesAPublicPageAFeedOrADelivery() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = project(owner);
        change(owner, projectId, 1, "Scripts retry on their own.", NARRATIVES);
        UUID endUser = audienceId(owner, "end_user");
        enable(owner, createdRuleId(createRule(owner, """
                {"name":"Everywhere","triggerType":"RELEASE_PUBLISHED","projectId":"%1$s",
                 "actions":[
                  {"actionType":"PUBLIC_CHANGELOG","audienceId":"%2$s","language":"vi"},
                  {"actionType":"SLACK","audienceId":"%2$s","language":"vi","secret":"%3$s"},
                  {"actionType":"EMAIL","audienceId":"%2$s","language":"vi","recipients":"ops@example.com"}]}
                """.formatted(projectId, endUser, slackWebhook())).andExpect(status().isCreated())))
                .andExpect(status().isOk());
        Scene scene = new Scene(owner, projectId, approvedRelease(owner, projectId, "1.4.0"));
        TranslationQueue.drain(context, jdbcTemplate);
        OPENAI.respond(200, completion("{\"terms\":[]}", 10, 2));
        ask(scene, 40_000).andExpect(status().isAccepted());
        worker.processOne();
        JsonNode texts = sent(JSON.readTree(OPENAI.requests().getFirst().body())).path("texts");
        Map<String, String> ids = new LinkedHashMap<>();
        texts.forEach(text -> ids.put(text.path("source").stringValue(), text.path("id").stringValue()));
        OPENAI.respond(200, completion("""
                {"terms":[{"term":"uploads","forms":[{"form":"nạp lên","texts":["%s"]},{"form":"tải lên","texts":["%s"]}]}]}"""
                .formatted(ids.get("Failed uploads are retried."), ids.get("Uploads finish by themselves.")), 10, 2));
        ask(scene, 40_000).andExpect(status().isAccepted());
        worker.processOne();
        publish(scene);
        deliverEverything();
        assertThat(jdbcTemplate.queryForList("SELECT status FROM automation_action_runs", String.class))
                .hasSize(3).containsOnly("SUCCEEDED");

        String slug = JsonPath.read(mockMvc.perform(get("/api/organization/slug").session(owner.session()))
                .andReturn().getResponse().getContentAsString(), "$.slug");
        UUID entryId = jdbcTemplate.queryForObject("SELECT id FROM public_changelog_entries", UUID.class);
        List<String> everywhere = new ArrayList<>(SLACK.messages());
        SMTP.messages().forEach(message -> everywhere.addAll(List.of(message.part("text/plain"), message.part("text/html"))));
        for (String path : List.of("/releases/" + entryId, "/rss.xml", "")) {
            everywhere.add(mockMvc.perform(get("/changelog/" + slug + path)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        }
        // "nạp lên" is in the operators' note alone, which goes nowhere; only the check puts it beside this one.
        assertThat(everywhere).hasSizeGreaterThanOrEqualTo(6).allSatisfy(text -> assertThat(text)
                .doesNotContain("term-check", "termCheck", "nạp lên", "Terms translated more than one way",
                        "Thuật ngữ được dịch theo nhiều cách"));
    }

    private record Scene(Owner owner, UUID projectId, UUID releaseId) {
    }

    private Scene translated() throws Exception {
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        UUID projectId = project(owner);
        change(owner, projectId, 1, "Scripts now retry failed uploads.", NARRATIVES);
        Scene scene = new Scene(owner, projectId, approvedRelease(owner, projectId, "1.4.0"));
        TranslationQueue.drain(context, jdbcTemplate);
        return scene;
    }

    // A check as its worker would leave it, with two cited texts.
    private UUID succeeded(Scene scene, String terms) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO release_term_checks (id, organization_id, project_id, release_id, source_language, target_language,
                    status, input_hash, text_count, estimated_tokens, requested_by, requester_name, requested_at, claimed_at,
                    completed_at, ai_provider, ai_model, input_tokens, output_tokens, terms, left_out)
                SELECT ?, r.organization_id, r.project_id, r.id, 'en', 'vi', 'SUCCEEDED', repeat('a', 64), 2, 900, u.id,
                    u.display_name, now(), now(), now(), 'openai', 'gpt-test', 1200, 80, ?::jsonb, '[]'
                FROM releases r JOIN app_users u ON u.organization_id = r.organization_id WHERE r.id = ?""", id, """
                {"texts":[{"id":"t1","source":"Uploads retry.","translation":"Nạp lên thử lại."},
                          {"id":"t2","source":"Uploads finish.","translation":"Tải lên hoàn tất."}],"terms":%s}""".formatted(terms),
                scene.releaseId());
        return id;
    }

    private ResultActions glossary(MockHttpSession session, String check, String term, String form) throws Exception {
        return mockMvc.perform(get("/glossary").session(session).header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .param("termCheck", check).param("term", term).param("form", form)).andExpect(status().isOk());
    }

    private static ResultActions opensEmpty(ResultActions page) throws Exception {
        return page.andExpect(content().string(not(containsString("Filled in from a term check"))))
                .andExpect(content().string(not(containsString("value=\"Uploads\""))))
                .andExpect(result -> assertThat(targetTerm(result)).isEmpty());
    }

    // The filled-in words as a browser reads them, or nothing without a form.
    private static String targetTerm(MvcResult result) throws Exception {
        Matcher field = Pattern.compile("<input[^>]* name=\"targetTerm\"[^>]* value=\"([^\"]*)\"")
                .matcher(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return field.find() ? HtmlUtils.htmlUnescape(field.group(1)) : "";
    }

    private ResultActions saveTranslation(Scene scene) throws Exception {
        return mockMvc.perform(post("/glossary/translations").session(scene.owner().session()).with(csrf())
                .param("sourceLanguage", "en").param("targetLanguage", "vi")
                .param("sourceTerm", "Uploads").param("targetTerm", "Tải lên"));
    }

    private UUID project(Owner owner) throws Exception {
        mockMvc.perform(put("/api/organization/release-languages").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());
        return createProject(owner);
    }

    private UUID change(Owner owner, UUID projectId, int number, String whatChanged, String narratives) {
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, number,
                "feat: change number " + number, "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, changeId, whatChanged, narratives);
        return changeId;
    }

    private List<String> reasons(Scene scene) throws Exception {
        JsonNode languages = JSON.readTree(view(scene.owner().session(), scene).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).path("languages");
        // The German change makes the English notes translations too, so they have a check of their own.
        assertThat(languages.findValuesAsString("language")).containsExactly("en", "vi");
        List<String> reasons = new ArrayList<>();
        languages.get(1).path("textsNotSent").forEach(text -> reasons.add(text.path("changeId").asString("null") + " " + text.path("field").stringValue() + " "
                + text.path("reason").stringValue()));
        return reasons;
    }

    private int estimate(Scene scene) throws Exception {
        return JsonPath.read(view(scene.owner().session(), scene).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.languages[0].estimatedTokens");
    }

    private ResultActions failed(Scene scene, int estimate, String code) throws Exception {
        ask(scene, estimate).andExpect(status().isAccepted());
        assertThat(worker.processOne()).isTrue();
        return view(scene.owner().session(), scene).andExpect(jsonPath("$.languages[0].latest.status").value("FAILED"))
                .andExpect(jsonPath("$.languages[0].latest.failureCode").value(code))
                .andExpect(jsonPath("$.languages[0].latest.terms").isEmpty());
    }

    private ResultActions view(MockHttpSession session, Scene scene) throws Exception {
        return mockMvc.perform(get(releaseApi(scene) + "/term-checks").session(session));
    }

    private ResultActions page(Scene scene, String language) throws Exception {
        return mockMvc.perform(get(releasePage(scene)).session(scene.owner().session())
                .header(HttpHeaders.ACCEPT_LANGUAGE, language)).andExpect(status().isOk());
    }

    private ResultActions ask(Scene scene, int estimate) throws Exception {
        return ask(scene.owner().session(), scene, "vi", estimate);
    }

    private ResultActions ask(MockHttpSession session, Scene scene, String language, int estimate) throws Exception {
        return mockMvc.perform(post(releaseApi(scene) + "/term-checks").session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"language\":\"%s\",\"estimatedTokens\":%d}".formatted(language, estimate)));
    }

    private ResultActions askOnPage(Scene scene, int estimate) throws Exception {
        return mockMvc.perform(post(releasePage(scene) + "/term-checks").session(scene.owner().session()).with(csrf())
                .param("language", "vi").param("estimatedTokens", "" + estimate));
    }

    private static ResultActions refused(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private void publish(Scene scene) throws Exception {
        mockMvc.perform(post(releaseApi(scene) + "/publish").session(scene.owner().session()).with(csrf()))
                .andExpect(status().isOk());
    }

    private void editNote(Scene scene, String audience) throws Exception {
        UUID noteId = jdbcTemplate.queryForObject("SELECT id FROM release_audience_notes WHERE release_id = ? "
                + "AND audience_code = ? AND language = 'vi'", UUID.class, scene.releaseId(), audience);
        mockMvc.perform(put(releaseApi(scene) + "/notes/{noteId}", noteId).session(scene.owner().session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"# Release 1.4.0\\n\\nDo người viết.\\n\"}"))
                .andExpect(status().isOk());
    }

    // The user message of a recorded request.
    private static JsonNode sent(JsonNode body) {
        return JSON.readTree(body.path("messages").get(1).path("content").stringValue());
    }

    private static String completion(String content, int inputTokens, int outputTokens) {
        ObjectNode completion = (ObjectNode) JSON.readTree(OpenAiStub.completionWithContent(content));
        completion.putObject("usage").put("prompt_tokens", inputTokens).put("completion_tokens", outputTokens);
        return JSON.writeValueAsString(completion);
    }

    private static String releaseApi(Scene scene) {
        return "/api" + releasePage(scene);
    }

    private static String releasePage(Scene scene) {
        return "/projects/" + scene.projectId() + "/releases/" + scene.releaseId();
    }
}
