package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.OpenAiStub;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChangeAiClassificationIntegrationTest extends PostgreSqlIntegrationTest {

    private static final OpenAiStub OPENAI = OpenAiStub.start();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private ChangeRepository changeRepository;

    @Autowired
    private ChangeAiClassificationService aiClassificationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void openAiProperties(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.ai.provider", () -> "openai");
        registry.add("releaseflow.ai.timeout", () -> "PT2S");
        registry.add("releaseflow.openai.base-url", OPENAI::baseUrl);
        registry.add("releaseflow.openai.api-key", () -> "sk-integration-test");
        registry.add("releaseflow.openai.model", () -> "test-model");
    }

    @AfterAll
    static void stopOpenAi() {
        OPENAI.close();
    }

    @BeforeEach
    @AfterEach
    void reset() {
        OPENAI.reset();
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
    // A change recorded before automatic AI can still be sent once; under ADR-0009 the AI may settle it.
    void aPersonCanClassifyAnUnknownChangeRecordedBeforeAutomaticAi() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "Tidy the exporter", List.of());
        OPENAI.respondWithClassification("fix", false, "It corrects how empty tables are exported.");

        classify(owner, projectId, changeId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("FIX"))
                .andExpect(jsonPath("$.breaking").value(false))
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.classificationSource").value("AI"))
                .andExpect(jsonPath("$.aiStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.aiProvider").value("OPENAI"))
                .andExpect(jsonPath("$.aiModel").value("test-model"))
                .andExpect(jsonPath("$.aiFailure", nullValue()))
                .andExpect(jsonPath("$.aiEligible").value(false))
                .andExpect(jsonPath("$.neutralSummary.whatChanged").value("It corrects how empty tables are exported."))
                .andExpect(jsonPath("$.contentLanguage").value("en"))
                .andExpect(jsonPath("$.reasons[0]").value("No category rule matched"))
                .andExpect(jsonPath("$.reasons[1]").value("Category from AI (OpenAI test-model)"));

        Change stored = changeRepository.findById(changeId).orElseThrow();
        assertThat(stored.getClassificationSource()).isEqualTo(ClassificationSource.AI);
        assertThat(stored.getAiAttemptedAt()).isNotNull();
        assertThat(OPENAI.requests()).hasSize(1);
        assertThat(OPENAI.requests().getFirst().authorization()).isEqualTo("Bearer sk-integration-test");

        classify(owner, projectId, changeId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("change_not_eligible_for_ai"));
        assertThat(OPENAI.requests()).hasSize(1);
    }

    @Test
    void recordsFailuresExplicitlyAndAllowsAHumanRetry() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "Rework storage", List.of("breaking-change"));
        OPENAI.respond(500, "{\"error\":{\"message\":\"upstream exploded\"}}");

        classify(owner, projectId, changeId)
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ai_classification_failed"))
                .andExpect(jsonPath("$.detail").value("AI classification failed. Recorded reason: OpenAI returned HTTP 500."));
        mockMvc.perform(get("/api/projects/{projectId}/changes", projectId).session(owner.session()))
                .andExpect(jsonPath("$[0].category").value("UNKNOWN"))
                .andExpect(jsonPath("$[0].needsReview").value(true))
                .andExpect(jsonPath("$[0].classificationSource").value("RULES"))
                .andExpect(jsonPath("$[0].aiStatus").value("FAILED"))
                .andExpect(jsonPath("$[0].aiFailure").value("OpenAI returned HTTP 500."))
                .andExpect(jsonPath("$[0].reviewTriggers[0].type").value("CLASSIFIER_FALLBACK"))
                .andExpect(jsonPath("$[0].aiEligible").value(true));

        OPENAI.respondWithClassification("maintenance", false, "It restructures storage internals.");
        classify(owner, projectId, changeId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("MAINTENANCE"))
                .andExpect(jsonPath("$.breaking").value(true))
                .andExpect(jsonPath("$.needsReview").value(true))
                .andExpect(jsonPath("$.aiStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.aiFailure", nullValue()))
                // The failed attempt stays on record, so a person still reviews the change.
                .andExpect(jsonPath("$.reviewTriggers[0].type").value("CLASSIFIER_FALLBACK"));
    }

    @Test
    void onlyUnknownChangesOfTheCurrentTenantCanBeClassified() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        Owner other = registerAndLogin("other@example.com");
        UUID projectId = createProject(owner.session());
        UUID otherProjectId = createProject(other.session());
        UUID classified = seedChange(owner, projectId, 1, "feat: add inbox", List.of());
        UUID unknown = seedChange(owner, projectId, 2, "Tidy the exporter", List.of());

        classify(owner, projectId, classified)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("change_not_eligible_for_ai"));
        classify(other, projectId, unknown)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("change_not_found"));
        classify(other, otherProjectId, unknown)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("change_not_found"));
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/ai-classification", projectId, unknown)
                        .session(owner.session()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/ai-classification", projectId, unknown)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        assertThat(OPENAI.requests()).isEmpty();
        assertThat(changeRepository.findById(unknown).orElseThrow().getAiStatus()).isEqualTo(AiStatus.NOT_REQUESTED);
    }

    @Test
    void classifiesFromTheInboxAndShowsTheOutcome() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        seedChange(owner, projectId, 1, "feat: add inbox", List.of());
        UUID unknown = seedChange(owner, projectId, 2, "Tidy the exporter", List.of());

        mockMvc.perform(get("/changes").session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "action=\"/projects/" + projectId + "/changes/" + unknown + "/ai-classification\"")))
                .andExpect(content().string(containsString("Classify with AI")))
                .andExpect(content().string(not(containsString("RELEASEFLOW_AI_PROVIDER"))));

        OPENAI.respond(503, "{}");
        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/ai-classification", projectId, unknown)
                        .session(owner.session())
                        .with(csrf())
                        .param("returnCategory", "unknown")
                        .param("returnStatus", ""))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/changes?project=" + projectId + "&category=unknown#change-" + unknown));
        mockMvc.perform(get("/changes").session(owner.session()).param("category", "unknown"))
                .andExpect(content().string(containsString("AI classification failed:")))
                .andExpect(content().string(containsString("OpenAI returned HTTP 503.")))
                .andExpect(content().string(containsString("Retry with AI")));

        OPENAI.respondWithClassification("documentation", false, "It only edits the README.");
        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/ai-classification", projectId, unknown)
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("/changes?project=" + projectId + "#change-" + unknown));
        mockMvc.perform(get("/changes").session(owner.session()))
                .andExpect(content().string(containsString("AI category")))
                .andExpect(content().string(containsString("title=\"Category chosen by OpenAI test-model\"")))
                .andExpect(content().string(containsString("Category from AI (OpenAI test-model)")))
                .andExpect(content().string(containsString("Summary (en)")))
                .andExpect(content().string(containsString("It only edits the README.")))
                .andExpect(content().string(not(containsString("Classify with AI"))))
                .andExpect(content().string(not(containsString("AI classification failed:"))));

        mockMvc.perform(post("/projects/{projectId}/changes/{changeId}/ai-classification", projectId, UUID.randomUUID())
                        .session(owner.session())
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("Change was not found.")));
    }

    @Test
    void aReturningAudienceGetsOnlyItsMissingNarrativeAndNothingElseChanges() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, changeId, "Tables export as CSV.", """
                {"operator":"Watch the export queue.","contributor":"Use ExportJob.","end_user":"Download any table."}""");

        // The estimate builds the request without sending it.
        assertThat(aiClassificationService.estimateMissingNarrativeTokens(owner.organizationId(), projectId, changeId))
                .isPositive();
        assertThat(OPENAI.requests()).isEmpty();

        // The answer also tries to change the category, the summary, and a narrative that exists.
        OPENAI.respondWithNarratives("fix", "Something else entirely.",
                Map.of("support", "Tell customers where the button is.", "operator", "Overwritten."));
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/missing-narratives", projectId, changeId)
                        .session(owner.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("FEATURE"))
                .andExpect(jsonPath("$.neutralSummary.whatChanged").value("Tables export as CSV."));

        // The request lists only the audience without a narrative.
        assertThat(OPENAI.requests()).singleElement().satisfies(request -> {
            String user = JsonPath.read(request.body(), "$.messages[1].content");
            assertThat(JsonPath.<List<String>>read(user, "$.audiences[*].code")).containsExactly("support");
        });
        assertThat(jdbcTemplate.queryForObject(
                "SELECT audience_narratives -> 'support' ->> 'body' FROM changes WHERE id = ?", String.class, changeId))
                .isEqualTo("Tell customers where the button is.");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT audience_narratives -> 'operator' ->> 'body' FROM changes WHERE id = ?", String.class, changeId))
                .isEqualTo("Watch the export queue.");

        // Nothing is missing now, so nothing more is asked.
        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/missing-narratives", projectId, changeId)
                        .session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        assertThat(OPENAI.requests()).hasSize(1);
    }

    // #113, ADR-0035 amended 2026-12-23: a closing sentence that only says nothing needs doing is
    // left out of the narrative and kept beside it, where only a reviewer reads it.
    @Test
    void aClosingSentenceThatOnlySaysNothingNeedsDoingIsKeptForReviewers() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "Tidy the uploader", List.of());
        OPENAI.respond(200, answer(false, "", "none", Map.of(
                "operator", "Backups retry once. No operational changes are required.",
                "contributor", "Use RetryPolicy. No action is needed: existing configurations keep working.",
                "support", "Fewer uploads fail. No product behavior has changed.",
                "end_user", "Uploads finish. No manual steps are needed for this update.")));

        classify(owner, projectId, changeId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.body").value("Backups retry once."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.leftOut")
                        .value("No operational changes are required."))
                .andExpect(jsonPath("$.audienceNarratives.operator").value("Backups retry once."))
                // Each of these tells the reader something, so it stays where it was.
                .andExpect(jsonPath("$.audienceNarrativeDetails.contributor.body")
                        .value("Use RetryPolicy. No action is needed: existing configurations keep working."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.contributor.leftOut").doesNotExist())
                .andExpect(jsonPath("$.audienceNarrativeDetails.support.body")
                        .value("Fewer uploads fail. No product behavior has changed."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.end_user.body")
                        .value("Uploads finish. No manual steps are needed for this update."));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT audience_narratives -> 'operator' ->> 'leftOut' FROM changes WHERE id = ?", String.class, changeId))
                .isEqualTo("No operational changes are required.");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT jsonb_exists(audience_narratives -> 'support', 'leftOut') FROM changes WHERE id = ?", Boolean.class, changeId))
                .as("a narrative with nothing left out stores what it always did").isFalse();
        assertThat(OPENAI.requests()).hasSize(1);

        String page = mockMvc.perform(get("/changes").param("project", projectId.toString()).session(owner.session()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Left out of the note:")))
                .andExpect(content().string(containsString("<q>No operational changes are required.</q>")))
                .andReturn().getResponse().getContentAsString();
        assertThat(page.split("narrative-left-out", -1)).as("only the operator's narrative left something out").hasSize(2);
        mockMvc.perform(get("/changes").param("project", projectId.toString()).session(owner.session())
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi"))
                .andExpect(content().string(containsString("Đã bỏ khỏi note:")))
                .andExpect(content().string(containsString("<q>No operational changes are required.</q>")));
    }

    // #111, ADR-0035 amended 2026-12-31: a passage the AI made up is said beside the narrative and
    // sends the change to review; one that is there is quoted.
    @Test
    void aNarrativeThatQuotesNothingOfTheChangeNeedsReviewAndSaysSo() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = seedChange(owner, projectId, 1, "Tidy the uploader", List.of());
        String answer = OpenAiStub.classification("fix", false, false, "Retries an upload.",
                Map.of("operator", "Backups retry once.", "end_user", "Recent backups load faster in the console."));
        ObjectNode content = (ObjectNode) JSON.readTree(answer);
        ((ObjectNode) content.path("narratives").path("operator")).put("evidence", "Description  of **#1**");
        ((ObjectNode) content.path("narratives").path("end_user")).put("evidence", "backups load faster");
        OPENAI.respond(200, OpenAiStub.completionWithContent(JSON.writeValueAsString(content)));

        classify(owner, projectId, changeId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("FIX"))
                .andExpect(jsonPath("$.breaking").value(false))
                .andExpect(jsonPath("$.needsReview").value(true))
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.evidence").value("Description  of **#1**"))
                .andExpect(jsonPath("$.audienceNarrativeDetails.end_user.evidence").value(""))
                .andExpect(jsonPath("$.audienceNarrativeDetails.end_user.body")
                        .value("Recent backups load faster in the console."))
                .andExpect(jsonPath("$.reviewTriggers[?(@.type == 'NARRATIVE_EVIDENCE_MISSING')].detail").value("end_user"));

        String page = mockMvc.perform(get("/changes").param("project", projectId.toString()).session(owner.session()))
                .andExpect(content().string(containsString("The AI quoted no passage of the change for its narrative: end_user")))
                .andExpect(content().string(containsString("Quoted by the AI:")))
                .andExpect(content().string(containsString("<q lang=\"\">Description  of **#1**</q>")))
                .andExpect(content().string(containsString("The AI quoted no passage that is in what it was sent.")))
                .andReturn().getResponse().getContentAsString();
        assertThat(page.split("narrative-evidence-missing", -1)).as("only the end user's").hasSize(2);
        mockMvc.perform(get("/changes").param("project", projectId.toString()).session(owner.session())
                        .header(HttpHeaders.ACCEPT_LANGUAGE, "vi"))
                .andExpect(content().string(containsString("AI không trích được đoạn nào của thay đổi cho narrative: end_user")))
                .andExpect(content().string(containsString("AI trích dẫn:")))
                .andExpect(content().string(containsString("AI không trích được đoạn nào có trong dữ liệu đã nhận.")));
    }

    // Asked for later, on a change a person reviewed: said beside the narrative, and nothing else moves.
    @Test
    void aMissingNarrativeThatQuotesNothingNeverSendsTheChangeBackToReview() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false,
                jdbcTemplate.queryForObject("SELECT id FROM app_users", UUID.class));
        TestChanges.summarize(jdbcTemplate, changeId, "Tables export as CSV.", """
                {"operator":"Watch the export queue.","contributor":"Use ExportJob.","end_user":"Download any table."}""");
        // Everything but the narratives; the summary is written again in today's shape, saying the same.
        String row = "SELECT (to_jsonb(c) - 'audience_narratives' - 'neutral_summary')::text FROM changes c WHERE id = ?";
        String before = jdbcTemplate.queryForObject(row, String.class, changeId);
        OPENAI.respond(200, OpenAiStub.completionWithContent(OpenAiStub.classification("feature", false, false,
                "Tables export as CSV.", Map.of("support", "Exports are faster.")).replace(OpenAiStub.TITLE, "faster exports")));

        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/missing-narratives", projectId, changeId)
                        .session(owner.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.needsReview").value(false))
                .andExpect(jsonPath("$.reviewTriggers").isEmpty())
                .andExpect(jsonPath("$.neutralSummary.whatChanged").value("Tables export as CSV."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.support.body").value("Exports are faster."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.support.evidence").value(""))
                // Recorded before passages were asked for: nothing is said about them.
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.evidence").doesNotExist());

        assertThat(jdbcTemplate.queryForObject(row, String.class, changeId)).isEqualTo(before);
        String page = mockMvc.perform(get("/changes").param("project", projectId.toString()).session(owner.session()))
                .andReturn().getResponse().getContentAsString();
        assertThat(page.split("narrative-evidence-missing", -1)).hasSize(2);
    }

    // "Nothing to do" may contradict a breaking change or a migration step, so a reviewer reads it there.
    @Test
    void aBreakingChangeOrOneWithAMigrationStepKeepsItsClosingSentence() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        String body = "Backups retry once. No operational changes are required.";
        UUID breaking = seedChange(owner, projectId, 1, "Tidy the uploader", List.of());
        OPENAI.respond(200, answer(true, "", "none", Map.of("operator", body)));
        classify(owner, projectId, breaking)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.body").value(body))
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.leftOut").doesNotExist());

        UUID migrated = seedChange(owner, projectId, 2, "Tidy the scheduler", List.of());
        OPENAI.respond(200, answer(false, "Restart the scheduler after upgrading.", "required", Map.of("operator", body)));
        classify(owner, projectId, migrated)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.body").value(body))
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.leftOut").doesNotExist());
    }

    @Test
    void aMissingNarrativeTheAiWritesIsFilteredTheSameWay() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, changeId, "Tables export as CSV.", """
                {"operator":"Watch the export queue.","contributor":"Use ExportJob.","end_user":"Download any table."}""");
        OPENAI.respondWithNarratives("feature", "Tables export as CSV.",
                Map.of("support", "Tell customers where the button is. No action is required from support."));

        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/missing-narratives", projectId, changeId)
                        .session(owner.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audienceNarrativeDetails.support.body").value("Tell customers where the button is."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.support.leftOut").value("No action is required from support."))
                .andExpect(jsonPath("$.audienceNarrativeDetails.operator.leftOut").doesNotExist());
    }

    // #245: a change classified with a summary may still get an answer without one later.
    @Test
    void aMissingNarrativesAnswerWithoutASummaryStoresNothing() throws Exception {
        Owner owner = registerAndLogin("owner@example.com");
        UUID projectId = createProject(owner.session());
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, changeId, "Tables export as CSV.", """
                {"operator":"Watch the export queue.","contributor":"Use ExportJob.","end_user":"Download any table."}""");
        Map<String, Object> before = jdbcTemplate.queryForMap("SELECT to_jsonb(c)::text AS row FROM changes c WHERE id = ?", changeId);
        OPENAI.respond(200, ChangeAiProcessingIntegrationTest.withoutSummary(10, true));

        mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/missing-narratives", projectId, changeId)
                        .session(owner.session()).with(csrf()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("ai_classification_failed"));

        assertThat(OPENAI.requests()).hasSize(1);
        assertThat(jdbcTemplate.queryForMap("SELECT to_jsonb(c)::text AS row FROM changes c WHERE id = ?", changeId)).isEqualTo(before);
    }

    private static String answer(boolean breaking, String migrationStep, String migrationKind,
                                 Map<String, String> narratives) {
        Map<String, Object> bodies = new java.util.LinkedHashMap<>();
        narratives.forEach((code, body) -> bodies.put(code, Map.of("relevance", "full", "evidence", OpenAiStub.TITLE, "headline", "", "body", body)));
        return OpenAiStub.completionWithContent(JSON.writeValueAsString(Map.of(
                "category", "fix",
                "breaking_change", breaking,
                "security_change", false,
                "needs_human_review", false,
                "neutral_core", Map.of(
                        "what_changed", "Retries a failed upload once.",
                        "why_changed", "Uploads failed on flaky networks.",
                        "technical_detail", "",
                        "migration_step", migrationStep,
                        "migration_kind", migrationKind,
                        "limitations", ""),
                "context_sufficiency", Map.of("score", 90, "reasons", List.of()),
                "narratives", bodies)));
    }

    private ResultActions classify(Owner owner, UUID projectId, UUID changeId) throws Exception {
        return mockMvc.perform(post("/api/projects/{projectId}/changes/{changeId}/ai-classification", projectId, changeId)
                .session(owner.session())
                .with(csrf()));
    }

    private UUID seedChange(Owner owner, UUID projectId, int number, String title, List<String> labels) {
        MergedPullRequest pullRequest = new MergedPullRequest(
                Integer.toString(number),
                number,
                title,
                "Description of #" + number,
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
        MvcResult result = mockMvc.perform(post("/api/projects")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ReleaseFlow\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private Owner registerAndLogin(String email) throws Exception {
        RegistrationRequest request = new RegistrationRequest();
        request.setOrganizationName(email);
        request.setDisplayName(email);
        request.setEmail(email);
        request.setPassword("owner-password");
        RegistrationResult registration = registrationService.register(request);
        MvcResult login = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", email)
                        .param("password", "owner-password"))
                .andExpect(status().isFound())
                .andReturn();
        return new Owner(registration.organizationId(), (MockHttpSession) login.getRequest().getSession(false));
    }

    private record Owner(UUID organizationId, MockHttpSession session) {
    }
}
