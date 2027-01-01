package com.hoangluongtran0309.releaseflow.audience;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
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
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AudienceIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String TEMPLATE = "- {{whatChanged}}{{#narrative}} — {{.}}{{/narrative}}";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM organization_translation_settings");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void registrationSeedsTheShippedAudiencesInTheOutputLanguage() throws Exception {
        Admin english = registerAndLogin("owner@example.com", "en");
        Admin vietnamese = registerAndLogin("chu@example.com", "vi");

        mockMvc.perform(get("/api/audiences").session(english.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].code").value(contains("contributor", "end_user", "operator", "support")))
                .andExpect(jsonPath("$[*].displayName").value(contains("Contributor", "End user", "Operator", "Support")))
                .andExpect(jsonPath("$[0].preset").value(true))
                .andExpect(jsonPath("$[0].communicationIntent", containsString("implementation detail")))
                .andExpect(jsonPath("$[2].templateBody", containsString("  - Detail: {{.}}")))
                .andExpect(jsonPath("$[3].preset").value(true))
                .andExpect(jsonPath("$[3].communicationIntent", containsString("what to tell them")));
        mockMvc.perform(get("/api/audiences").session(vietnamese.session()))
                // Listed by display name, so the Vietnamese order differs.
                .andExpect(jsonPath("$[*].displayName").value(contains("Hỗ trợ", "Lập trình viên", "Người dùng cuối", "Vận hành")))
                .andExpect(jsonPath("$[3].templateBody", containsString("  - Lý do: {{.}}")))
                .andExpect(jsonPath("$[3].communicationIntent", containsString("operational risk")));
    }

    @Test
    void createsUpdatesAndPreviewsAnAudience() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");

        MvcResult created = create(admin, "  Leadership ", "Leaders", "Business impact only.", TEMPLATE)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("leadership"))
                .andExpect(jsonPath("$.displayName").value("Leaders"))
                .andExpect(jsonPath("$.preset").value(false))
                .andReturn();
        UUID audienceId = UUID.fromString(JsonPath.read(created.getResponse().getContentAsString(), "$.id"));

        create(admin, "LEADERSHIP", "Again", "", TEMPLATE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("audience_code_taken"));
        create(admin, "9lives", "Cats", "", TEMPLATE)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.errors.code", containsString("starting with a letter")));
        create(admin, "board", "Board", "", "{{#whatChanged}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("template_invalid"));
        create(admin, "board", "Board", "", "{{narratives.operator}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("template_narratives_path"));

        mockMvc.perform(put("/api/audiences/{id}", audienceId)
                        .session(admin.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"renamed","displayName":"  Board  ","communicationIntent":"Money.",
                                 "templateBody":"* {{whatChanged}}"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("leadership"))
                .andExpect(jsonPath("$.displayName").value("Board"))
                .andExpect(jsonPath("$.communicationIntent").value("Money."))
                .andExpect(jsonPath("$.templateBody").value("* {{whatChanged}}"));

        mockMvc.perform(post("/api/audiences/preview")
                        .session(admin.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateBody\":\"## {{whatChanged}}\\n\\n<b>{{narrative}}</b>\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markdown", containsString("## A safer deployment workflow is now available.")))
                .andExpect(jsonPath("$.html", containsString("<h2>A safer deployment workflow is now available.</h2>")))
                .andExpect(jsonPath("$.html", containsString("&lt;b&gt;")));
        mockMvc.perform(post("/api/audiences/preview")
                        .session(admin.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateBody\":\"{{unknownVariable}}\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("template_invalid"));
    }

    @Test
    void limitsTheNumberOfAudiencesAndKeepsTheLastOne() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");
        // Registration seeds the four presets.
        for (int index = 5; index <= AudienceService.MAX_AUDIENCES; index++) {
            create(admin, "audience_" + index, "Audience " + index, "", TEMPLATE).andExpect(status().isCreated());
        }
        create(admin, "one_too_many", "Too many", "", TEMPLATE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("audience_limit"));

        String list = mockMvc.perform(get("/api/audiences").session(admin.session()))
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(list, "$[*].id");
        for (String id : ids.subList(1, ids.size())) {
            mockMvc.perform(delete("/api/audiences/{id}", id).session(admin.session()).with(csrf()))
                    .andExpect(status().isNoContent());
        }
        mockMvc.perform(delete("/api/audiences/{id}", ids.getFirst()).session(admin.session()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("audience_last"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audience_definitions WHERE organization_id = ?", Integer.class, admin.organizationId()
        )).isEqualTo(1);
    }

    @Test
    void resetsOnlyShippedAudiencesInTheCurrentOutputLanguage() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");
        UUID operator = idOf(admin, "operator");
        mockMvc.perform(put("/api/audiences/{id}", operator)
                        .session(admin.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Ops\",\"communicationIntent\":\"\",\"templateBody\":\"{{whatChanged}}\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/organization/output-language")
                        .session(admin.session())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outputLanguage\":\"vi\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", operator).session(admin.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Vận hành"))
                .andExpect(jsonPath("$.communicationIntent", containsString("operational risk")))
                .andExpect(jsonPath("$.templateBody", containsString("  - Cách chuyển đổi: {{migrationStep}}")))
                .andExpect(jsonPath("$.preset").value(true));

        UUID custom = UUID.fromString(JsonPath.read(create(admin, "board", "Board", "", TEMPLATE)
                .andReturn().getResponse().getContentAsString(), "$.id"));
        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", custom).session(admin.session()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("audience_not_preset"));
    }

    // ADR-0035: an Organization registered before the support preset adds an audience
    // coded support and resets it to the preset, which it then follows.
    @Test
    void anAudienceAddedUnderAShippedCodeResetsToThatPreset() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");
        jdbcTemplate.update("DELETE FROM audience_definitions WHERE organization_id = ? AND code = 'support'",
                admin.organizationId());
        mockMvc.perform(put("/api/organization/release-languages").session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());

        UUID support = UUID.fromString(JsonPath.read(create(admin, "support", "Helpdesk", "Customers.", TEMPLATE)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.preset").value(false))
                .andExpect(jsonPath("$.templateVariants.vi").value(TEMPLATE))
                .andReturn().getResponse().getContentAsString(), "$.id"));

        AudiencePresets.Preset english = AudiencePresets.find("support", "en").orElseThrow();
        AudiencePresets.Preset vietnamese = AudiencePresets.find("support", "vi").orElseThrow();
        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", support).session(admin.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("support"))
                .andExpect(jsonPath("$.preset").value(true))
                .andExpect(jsonPath("$.displayName").value("Support"))
                .andExpect(jsonPath("$.communicationIntent").value(AudiencePresets.SUPPORT_INTENT))
                .andExpect(jsonPath("$.templateBody").value(english.templateBody()))
                .andExpect(jsonPath("$.footerTemplateBody").value(english.footerBody()))
                .andExpect(jsonPath("$.templateVariants.vi").value(vietnamese.templateBody()))
                .andExpect(jsonPath("$.footerTemplateVariants.vi").value(vietnamese.footerBody()));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT preset FROM audience_definitions WHERE id = ?", Boolean.class, support)).isTrue();

        // From then on it is a preset: a later reset restores a language template too.
        mockMvc.perform(put("/api/audiences/{id}/templates/vi", support).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"templateBody\":\"- {{headline}}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.templateVariants.vi").value("- {{headline}}"));
        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", support).session(admin.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preset").value(true))
                .andExpect(jsonPath("$.templateVariants.vi").value(vietnamese.templateBody()));
    }

    // A language added after the reset starts from the shipped template in that language.
    @Test
    void anAudienceResetToAPresetFollowsItInALanguageAddedLater() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");
        jdbcTemplate.update("DELETE FROM audience_definitions WHERE organization_id = ? AND code = 'support'",
                admin.organizationId());
        UUID support = UUID.fromString(JsonPath.read(create(admin, "support", "Helpdesk", "", TEMPLATE)
                .andReturn().getResponse().getContentAsString(), "$.id"));
        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", support).session(admin.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.templateVariants").isEmpty());

        mockMvc.perform(put("/api/organization/release-languages").session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());
        AudiencePresets.Preset vietnamese = AudiencePresets.find("support", "vi").orElseThrow();
        mockMvc.perform(get("/api/audiences/{id}", support).session(admin.session()))
                .andExpect(jsonPath("$.templateVariants.vi").value(vietnamese.templateBody()))
                .andExpect(jsonPath("$.footerTemplateVariants.vi").value(vietnamese.footerBody()));
    }

    // ADR-0037: a footer per audience and language, kept when a caller leaves it out.
    @Test
    void anAudienceHasAFooterThatCallersWrittenBeforeItKeep() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");
        mockMvc.perform(put("/api/organization/release-languages").session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetLanguages\":[\"en\",\"vi\"]}"))
                .andExpect(status().isOk());
        UUID operator = idOf(admin, "operator");

        mockMvc.perform(get("/api/audiences/{id}", operator).session(admin.session()))
                .andExpect(jsonPath("$.footerTemplateBody", containsString("**Compare:** [{{previousVersion}}...{{version}}]")))
                .andExpect(jsonPath("$.footerTemplateBody", not(containsString("releaseUrl"))))
                .andExpect(jsonPath("$.footerTemplateVariants.vi", containsString("**So sánh:**")));
        UUID board = UUID.fromString(JsonPath.read(create(admin, "board", "Board", "", TEMPLATE)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.footerTemplateBody").value(""))
                .andExpect(jsonPath("$.footerTemplateVariants.vi").value(""))
                .andReturn().getResponse().getContentAsString(), "$.id"));

        String footer = "{{#releaseUrl}}[Install {{version}}]({{releaseUrl}}){{/releaseUrl}}";
        mockMvc.perform(put("/api/audiences/{id}", board).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(Map.of("displayName", "Board", "templateBody", TEMPLATE,
                                "footerTemplateBody", footer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.footerTemplateBody").value(footer));
        mockMvc.perform(put("/api/audiences/{id}", board).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Board\",\"templateBody\":\"{{whatChanged}}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.footerTemplateBody").value(footer));
        for (String invalid : List.of("{{whatChanged}}", "{{#compareUrl}}open", "{{tag}}")) {
            mockMvc.perform(put("/api/audiences/{id}", board).session(admin.session()).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(OBJECT_MAPPER.writeValueAsString(Map.of("displayName", "Board", "templateBody", TEMPLATE,
                                    "footerTemplateBody", invalid))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("template_invalid"));
        }
        mockMvc.perform(put("/api/audiences/{id}/templates/vi", board).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateBody\":\"- {{whatChanged}}\",\"footerTemplateBody\":\"{{#compareUrl}}So sánh{{/compareUrl}}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.footerTemplateVariants.vi").value("{{#compareUrl}}So sánh{{/compareUrl}}"));
        mockMvc.perform(put("/api/audiences/{id}/templates/vi", board).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateBody\":\"- {{headline}}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.footerTemplateVariants.vi").value("{{#compareUrl}}So sánh{{/compareUrl}}"));
        mockMvc.perform(put("/api/audiences/{id}/templates/vi", board).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateBody\":\"- {{headline}}\",\"footerTemplateBody\":\"{{headline}}\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("template_invalid"));

        mockMvc.perform(post("/api/audiences/preview").session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(Map.of("templateBody", "- {{whatChanged}}",
                                "footerTemplateBody", footer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markdown").value("- A safer deployment workflow is now available.\n\n"
                        + "[Install v1.4.0](https://github.com/acme/app/releases/tag/v1.4.0)\n"));
        mockMvc.perform(post("/api/audiences/preview").session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateBody\":\"- {{whatChanged}}\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markdown").value("- A safer deployment workflow is now available."));

        // Resetting a shipped audience adopts the shipped footer in every language.
        mockMvc.perform(put("/api/audiences/{id}", operator).session(admin.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(Map.of("displayName", "Ops", "templateBody", TEMPLATE,
                                "footerTemplateBody", ""))))
                .andExpect(jsonPath("$.footerTemplateBody").value(""));
        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", operator).session(admin.session()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.footerTemplateBody", containsString("**Upgrade guide:**")))
                .andExpect(jsonPath("$.footerTemplateVariants.vi", containsString("**Hướng dẫn nâng cấp:**")));
    }

    @Test
    void onlyAdministratorsOfTheOrganizationManageItsAudiences() throws Exception {
        Admin admin = registerAndLogin("owner@example.com", "en");
        Admin other = registerAndLogin("other@example.com", "en");
        UUID operator = idOf(admin, "operator");
        MockHttpSession member = member(admin.organizationId());

        mockMvc.perform(get("/api/audiences").session(member)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/audiences").session(member).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/audiences").session(member)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/audiences")).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/audiences/{id}", operator).session(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("audience_not_found"));
        mockMvc.perform(put("/api/audiences/{id}", operator).session(other.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Taken\",\"templateBody\":\"{{whatChanged}}\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/audiences/{id}", operator).session(other.session()).with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/audiences/{id}/reset-to-preset", operator).session(other.session()).with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/audiences/{id}", operator).session(admin.session()))
                .andExpect(jsonPath("$.displayName").value("Operator"));
    }

    private ResultActions create(Admin admin, String code, String name, String intent, String template) throws Exception {
        return mockMvc.perform(post("/api/audiences")
                .session(admin.session())
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(OBJECT_MAPPER.writeValueAsString(Map.of(
                        "code", code,
                        "displayName", name,
                        "communicationIntent", intent,
                        "templateBody", template
                ))));
    }

    private UUID idOf(Admin admin, String code) throws Exception {
        String list = mockMvc.perform(get("/api/audiences").session(admin.session()))
                .andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(list, "$[?(@.code == '" + code + "')].id");
        return UUID.fromString(ids.getFirst());
    }

    private MockHttpSession member(UUID organizationId) throws Exception {
        jdbcTemplate.update(
                """
                        INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at)
                        VALUES (?, ?, 'member@example.com', ?, 'Member', 'MEMBER', now())
                        """,
                UUID.randomUUID(),
                organizationId,
                passwordEncoder.encode("member-password")
        );
        return login("member@example.com", "member-password");
    }

    private Admin registerAndLogin(String email, String language) throws Exception {
        RegistrationRequest request = new RegistrationRequest();
        request.setOrganizationName(email);
        request.setDisplayName("Mai Tran");
        request.setEmail(email);
        request.setPassword("owner-password");
        request.setOutputLanguage(language);
        RegistrationResult registration = registrationService.register(request);
        return new Admin(registration.organizationId(), login(email, "owner-password"));
    }

    private MockHttpSession login(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", email)
                        .param("password", password))
                .andExpect(status().isFound())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private record Admin(UUID organizationId, MockHttpSession session) {
    }
}
