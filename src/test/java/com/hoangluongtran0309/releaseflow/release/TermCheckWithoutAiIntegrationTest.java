package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.automation.AutomationIntegrationTestBase;
import com.hoangluongtran0309.releaseflow.support.DeepLStub;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.hoangluongtran0309.releaseflow.translation.TranslationQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** AI is optional (ADR-0049): with no provider nothing is offered, and an earlier result still shows. */
class TermCheckWithoutAiIntegrationTest extends AutomationIntegrationTestBase {

    private static final DeepLStub DEEPL = DeepLStub.start();

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TermCheckWorker worker;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.ai.provider", () -> "");
        registry.add("releaseflow.translation.provider", () -> "deepl");
        registry.add("releaseflow.deepl.api-key", () -> "deepl-test-key:fx");
        registry.add("releaseflow.deepl.base-url", DEEPL::baseUrl);
    }

    @AfterAll
    static void stopDeepL() {
        DEEPL.close();
    }

    @Test
    void offersNothingAndStillShowsAnEarlierResult() throws Exception {
        DEEPL.reset();
        Owner owner = registerAndLogin("owner@example.com", "Mai Tran");
        mockMvc.perform(put("/api/organization/release-languages").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());
        UUID projectId = createProject(owner);
        UUID changeId = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1, "feat: retry failed uploads",
                "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, changeId, "Scripts now retry failed uploads.", "{}");
        UUID releaseId = approvedRelease(owner, projectId, "1.4.0");
        TranslationQueue.drain(context, jdbcTemplate);
        String page = "/projects/" + projectId + "/releases/" + releaseId;

        mockMvc.perform(get(page).session(owner.session())).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("term-checks-heading"))));
        mockMvc.perform(get("/api" + page + "/term-checks").session(owner.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.aiProvider").isEmpty())
                .andExpect(jsonPath("$.languages").isEmpty());
        mockMvc.perform(post("/api" + page + "/term-checks").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"vi\",\"estimatedTokens\":40000}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("term_check_unavailable"));

        // One asked for before the provider was taken away is closed rather than kept for another one.
        jdbcTemplate.update("""
                INSERT INTO release_term_checks (id, organization_id, project_id, release_id, source_language, target_language,
                    status, input_hash, text_count, estimated_tokens, requested_by, requester_name, requested_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'en', 'vi', 'PENDING', repeat('a', 64), 4, 900, ?, 'Mai Tran', now())
                """, owner.organizationId(), projectId, releaseId, owner.userId());
        assertThat(worker.processOne()).isFalse();
        mockMvc.perform(get(page).session(owner.session()))
                .andExpect(content().string(containsString("The check stopped before its answer was recorded.")))
                .andExpect(content().string(not(containsString("Check again"))));

        jdbcTemplate.update("""
                INSERT INTO release_term_checks (id, organization_id, project_id, release_id, source_language, target_language,
                    status, input_hash, text_count, estimated_tokens, requested_by, requester_name, requested_at,
                    claimed_at, completed_at, ai_provider, ai_model, terms, left_out)
                VALUES (gen_random_uuid(), ?, ?, ?, 'en', 'vi', 'SUCCEEDED', repeat('a', 64), 4, 900, ?, 'Mai Tran', now(),
                    now(), now(), 'anthropic', 'claude-test', '{"texts":[],"terms":[]}', '[]')
                """, owner.organizationId(), projectId, releaseId, owner.userId());
        mockMvc.perform(get(page).session(owner.session()))
                .andExpect(content().string(containsString("It may have missed some.")))
                .andExpect(content().string(containsString("Anthropic did not report the tokens it used.")))
                .andExpect(content().string(not(containsString("Check again"))));
    }
}
