package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.account.OrganizationSlugService;
import com.hoangluongtran0309.releaseflow.account.OutputLanguageService;
import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.audience.AudienceRequest;
import com.hoangluongtran0309.releaseflow.audience.AudienceService;
import com.hoangluongtran0309.releaseflow.audience.NewAudienceRequest;
import com.hoangluongtran0309.releaseflow.audience.ReleaseLanguageService;
import com.hoangluongtran0309.releaseflow.audience.ReleaseLanguagesRequest;
import com.hoangluongtran0309.releaseflow.automation.AutomationIntegrationTestBase;
import com.hoangluongtran0309.releaseflow.automation.AutomationRuleRequest;
import com.hoangluongtran0309.releaseflow.automation.AutomationRuleService;
import com.hoangluongtran0309.releaseflow.automation.AutomationRunService;
import com.hoangluongtran0309.releaseflow.automation.ExecuteRuleRequest;
import com.hoangluongtran0309.releaseflow.category.CategoryRequest;
import com.hoangluongtran0309.releaseflow.category.CategoryService;
import com.hoangluongtran0309.releaseflow.category.CategorySuggestionDecisionRequest;
import com.hoangluongtran0309.releaseflow.category.CategorySuggestionService;
import com.hoangluongtran0309.releaseflow.category.NewCategoryRequest;
import com.hoangluongtran0309.releaseflow.project.IntegrationSourceRequest;
import com.hoangluongtran0309.releaseflow.project.IntegrationSourceService;
import com.hoangluongtran0309.releaseflow.project.ProjectContextRequest;
import com.hoangluongtran0309.releaseflow.project.ProjectService;
import com.hoangluongtran0309.releaseflow.project.SourceReconnectRequest;
import com.hoangluongtran0309.releaseflow.project.SourceTokenRequest;
import com.hoangluongtran0309.releaseflow.project.WebhookSecretRequest;
import com.hoangluongtran0309.releaseflow.support.LinearStub;
import com.hoangluongtran0309.releaseflow.support.SessionPrincipal;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.hoangluongtran0309.releaseflow.translation.FixedTranslationRequest;
import com.hoangluongtran0309.releaseflow.translation.GlossaryService;
import com.hoangluongtran0309.releaseflow.translation.KeptTermsRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every administrator-only write refuses a member in its own service, not by URL alone (#159):
 * called directly with a signed-in member, each is refused and leaves every row of the
 * Organization as it was; with the administrator, the same call goes through and changes
 * something. One dynamic test per write, each on an Organization of its own.
 */
class AdministratorServicesIntegrationTest extends AutomationIntegrationTestBase {

    private static final LinearStub LINEAR = LinearStub.start();
    private static final String TEAM = "11111111-1111-4111-8111-111111111111";
    private static final String WORKSPACE = "22222222-2222-4222-8222-222222222222";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private AudienceService audiences;
    @Autowired private ReleaseLanguageService releaseLanguages;
    @Autowired private CategoryService categories;
    @Autowired private CategorySuggestionService suggestions;
    @Autowired private GlossaryService glossary;
    @Autowired private IntegrationSourceService sources;
    @Autowired private SourceImportService imports;
    @Autowired private ProjectSensitivePathService sensitivePaths;
    @Autowired private ProjectService projects;
    @Autowired private OutputLanguageService outputLanguage;
    @Autowired private OrganizationSlugService slugs;
    @Autowired private AutomationRuleService rules;
    @Autowired private AutomationRunService runs;
    @Autowired private ChangeExclusionService exclusions;

    private final AtomicInteger organizations = new AtomicInteger();

    @DynamicPropertySource
    static void linear(DynamicPropertyRegistry registry) {
        registry.add("releaseflow.linear.api-base-url", LINEAR::baseUrl);
        registry.add("releaseflow.linear.timeout", () -> "PT2S");
    }

    @AfterAll
    static void stopLinear() {
        LINEAR.close();
    }

    /** One Organization: its administrator, a member, and a Project. */
    private record World(Owner owner, ReleaseFlowPrincipal admin, ReleaseFlowPrincipal member, UUID project) {
    }

    @FunctionalInterface
    private interface Write {
        void as(ReleaseFlowPrincipal person) throws Exception;
    }

    @FunctionalInterface
    private interface Prepare {
        Write on(World world) throws Exception;
    }

    private record Case(String name, Prepare prepare) {
    }

    @TestFactory
    Stream<DynamicTest> eachAdministratorOnlyWriteRefusesAMemberAndChangesNothing() {
        return cases().stream().map(write -> DynamicTest.dynamicTest(write.name(), () -> {
            World world = world();
            Write call = write.prepare().on(world);
            String before = snapshot(world);
            assertThatThrownBy(() -> call.as(world.member()))
                    .as(write.name() + " refuses a member")
                    .isInstanceOf(AccessDeniedException.class);
            assertThat(snapshot(world)).as(write.name() + " changed nothing for a member").isEqualTo(before);
            call.as(world.admin());
            assertThat(snapshot(world)).as(write.name() + " went through for an administrator").isNotEqualTo(before);
        }));
    }

    private List<Case> cases() {
        List<Case> cases = new ArrayList<>();
        // Audiences.
        cases.add(new Case("AudienceService.create", world -> who -> audiences.create(who,
                read("{\"code\":\"leadership\",\"displayName\":\"Leadership\",\"communicationIntent\":\"\","
                        + "\"templateBody\":\"- {{whatChanged}}\"}", NewAudienceRequest.class))));
        cases.add(new Case("AudienceService.update", world -> {
            UUID audience = audienceId(world.owner(), "end_user");
            return who -> audiences.update(who, audience, read("{\"displayName\":\"Customers\","
                    + "\"communicationIntent\":\"\",\"templateBody\":\"- {{whatChanged}}\"}", AudienceRequest.class));
        }));
        cases.add(new Case("AudienceService.updateTemplate", world -> {
            UUID audience = audienceId(world.owner(), "end_user");
            return who -> audiences.updateTemplate(who, audience, "en", "- **{{whatChanged}}**", "");
        }));
        cases.add(new Case("AudienceService.delete", world -> {
            UUID audience = createAudience(world.owner(), "leadership", "Leadership");
            return who -> audiences.delete(who, audience);
        }));
        cases.add(new Case("AudienceService.retire", world -> {
            UUID audience = audienceId(world.owner(), "support");
            return who -> audiences.retire(who, audience);
        }));
        cases.add(new Case("AudienceService.restore", world -> {
            UUID audience = audienceId(world.owner(), "support");
            audiences.retire(world.admin(), audience);
            return who -> audiences.restore(who, audience);
        }));
        cases.add(new Case("AudienceService.resetToPreset", world -> {
            UUID audience = audienceId(world.owner(), "end_user");
            audiences.updateTemplate(world.admin(), audience, "en", "- **{{whatChanged}}**", "");
            return who -> audiences.resetToPreset(who, audience);
        }));
        cases.add(new Case("ReleaseLanguageService.replace", world -> who -> releaseLanguages.replace(who,
                read("{\"targetLanguages\":[\"en\",\"vi\"]}", ReleaseLanguagesRequest.class))));
        // Categories and what the AI proposes.
        cases.add(new Case("CategoryService.create", world -> who -> categories.create(who,
                read("{\"code\":\"COMPLIANCE\",\"displayName\":\"Compliance\",\"group\":\"OTHER\"}", NewCategoryRequest.class))));
        cases.add(new Case("CategoryService.update", world -> {
            UUID category = category(world);
            return who -> categories.update(who, category,
                    read("{\"displayName\":\"Audit\",\"group\":\"OTHER\"}", CategoryRequest.class));
        }));
        cases.add(new Case("CategoryService.archive", world -> {
            UUID category = category(world);
            return who -> categories.archive(who, category);
        }));
        cases.add(new Case("CategoryService.unarchive", world -> {
            UUID category = category(world);
            categories.archive(world.admin(), category);
            return who -> categories.unarchive(who, category);
        }));
        cases.add(new Case("CategorySuggestionService.decide", world -> {
            UUID suggestion = suggestion(world);
            return who -> suggestions.decide(who, suggestion,
                    read("{\"decision\":\"REJECTED\"}", CategorySuggestionDecisionRequest.class));
        }));
        // The glossary.
        cases.add(new Case("GlossaryService.addKeptTerms", world -> who -> glossary.addKeptTerms(who,
                read("{\"terms\":[\"dbvault\"]}", KeptTermsRequest.class))));
        cases.add(new Case("GlossaryService.addTranslation", world -> {
            vietnamese(world);
            return who -> glossary.addTranslation(who, translation());
        }));
        cases.add(new Case("GlossaryService.deleteKeptTerm", world -> {
            UUID term = glossary.addKeptTerms(world.admin(), read("{\"terms\":[\"dbvault\"]}", KeptTermsRequest.class))
                    .getFirst().id();
            return who -> glossary.deleteKeptTerm(who, term);
        }));
        cases.add(new Case("GlossaryService.deleteTranslation", world -> {
            vietnamese(world);
            UUID translation = glossary.addTranslation(world.admin(), translation()).id();
            return who -> glossary.deleteTranslation(who, translation);
        }));
        // Sources and their history.
        cases.add(new Case("IntegrationSourceService.create", world -> who -> sources.create(who, world.project(),
                read("{\"type\":\"GITHUB\",\"owner\":\"acme\",\"repository\":\"app\"}", IntegrationSourceRequest.class))));
        cases.add(new Case("IntegrationSourceService.replaceToken", world -> {
            UUID source = github(world);
            return who -> sources.replaceToken(who, world.project(), source,
                    read("{\"token\":\"" + GITHUB_TOKEN + "\"}", SourceTokenRequest.class));
        }));
        cases.add(new Case("IntegrationSourceService.disconnect", world -> {
            UUID source = github(world);
            return who -> sources.disconnect(who, world.project(), source);
        }));
        cases.add(new Case("IntegrationSourceService.reconnect", world -> {
            UUID source = github(world);
            sources.disconnect(world.admin(), world.project(), source);
            return who -> sources.reconnect(who, world.project(), source, read("{}", SourceReconnectRequest.class));
        }));
        cases.add(new Case("IntegrationSourceService.generateSecret", world -> {
            UUID source = github(world);
            return who -> sources.generateSecret(who, world.project(), source);
        }));
        cases.add(new Case("IntegrationSourceService.replaceSecret", world -> {
            LINEAR.respondWithTeam(TEAM, WORKSPACE, "OPS");
            UUID source = sources.create(world.admin(), world.project(), read("{\"type\":\"LINEAR\",\"teamId\":\"" + TEAM
                    + "\",\"webhookSecret\":\"lin_wh_first\",\"apiToken\":\"lin_api_key\"}", IntegrationSourceRequest.class))
                    .getId();
            return who -> sources.replaceSecret(who, world.project(), source,
                    read("{\"webhookSecret\":\"lin_wh_second\"}", WebhookSecretRequest.class));
        }));
        cases.add(new Case("SourceImportService.startImport", world -> {
            UUID source = connectGitHubSource(world.owner(), world.project(), "app");
            return who -> imports.startImport(who, world.project(), source);
        }));
        cases.add(new Case("SourceImportService.resume", world -> {
            UUID source = connectGitHubSource(world.owner(), world.project(), "app");
            imports.startImport(world.admin(), world.project(), source);
            jdbcTemplate.update("UPDATE source_sync_jobs SET status = 'FAILED', completed_at = now(), "
                    + "last_error = 'provider_unavailable' WHERE source_id = ?", source);
            return who -> imports.resume(who, world.project(), source);
        }));
        // What a Project and the Organization say about themselves.
        cases.add(new Case("ProjectSensitivePathService.replace", world -> who -> sensitivePaths.replace(who,
                world.project(), read("{\"additions\":[\"secrets/**\"]}", SensitivePathsRequest.class))));
        cases.add(new Case("ProjectService.replaceContext", world -> who -> projects.replaceContext(who, world.project(),
                read("{\"context\":\"dbvault backs up databases to object storage.\"}", ProjectContextRequest.class))));
        cases.add(new Case("OutputLanguageService.change", world -> who -> outputLanguage.change(who, "vi")));
        cases.add(new Case("OrganizationSlugService.change", world -> who -> slugs.change(who,
                "acme-" + world.owner().organizationId().toString().substring(0, 8))));
        // Automation rules and their runs.
        cases.add(new Case("AutomationRuleService.create", world -> {
            AutomationRuleRequest rule = slack(world, "MANUAL");
            return who -> rules.create(who, rule);
        }));
        cases.add(new Case("AutomationRuleService.update", world -> {
            UUID rule = rules.create(world.admin(), slack(world, "MANUAL")).id();
            AutomationRuleRequest renamed = read(slackRule("Renamed", "MANUAL", world.project(),
                    audienceId(world.owner(), "end_user"), "en"), AutomationRuleRequest.class);
            return who -> rules.update(who, rule, renamed);
        }));
        cases.add(new Case("AutomationRuleService.rotateWebhookSecret", world -> {
            UUID rule = rules.create(world.admin(), read(webhookRule("Called", world.project(),
                    audienceId(world.owner(), "end_user")), AutomationRuleRequest.class)).id();
            return who -> rules.rotateWebhookSecret(who, rule);
        }));
        cases.add(new Case("AutomationRuleService.enable", world -> {
            UUID rule = rules.create(world.admin(), slack(world, "MANUAL")).id();
            return who -> rules.enable(who, rule);
        }));
        cases.add(new Case("AutomationRuleService.disable", world -> {
            UUID rule = rules.create(world.admin(), slack(world, "MANUAL")).id();
            rules.enable(world.admin(), rule);
            return who -> rules.disable(who, rule);
        }));
        cases.add(new Case("AutomationRuleService.archive", world -> {
            UUID rule = rules.create(world.admin(), slack(world, "MANUAL")).id();
            return who -> rules.archive(who, rule);
        }));
        cases.add(new Case("AutomationRunService.execute", world -> {
            UUID rule = manualRule(world);
            UUID release = publishedRelease(world.owner(), world.project(), "1.0.0");
            return who -> runs.execute(who, rule, execute(release));
        }));
        cases.add(new Case("AutomationRunService.retry", world -> {
            UUID rule = manualRule(world);
            UUID release = publishedRelease(world.owner(), world.project(), "1.0.0");
            SLACK.respondWith(400);
            UUID run = runs.execute(world.admin(), rule, execute(release)).id();
            deliverEverything();
            return who -> runs.retry(who, run, true);
        }));
        cases.add(new Case("AutomationRunService.cancel", world -> {
            UUID rule = manualRule(world);
            UUID release = publishedRelease(world.owner(), world.project(), "1.0.0");
            UUID run = runs.execute(world.admin(), rule, execute(release)).id();
            return who -> runs.cancel(who, run);
        }));
        // Saying a change never ships.
        cases.add(new Case("ChangeExclusionService.exclude", world -> {
            UUID change = change(world);
            return who -> exclusions.exclude(who, world.project(), change,
                    read("{\"reason\":\"Never ships.\"}", ChangeExclusionRequest.class));
        }));
        cases.add(new Case("ChangeExclusionService.include", world -> {
            UUID change = change(world);
            exclusions.exclude(world.admin(), world.project(), change, read("{\"reason\":\"Never ships.\"}",
                    ChangeExclusionRequest.class));
            return who -> exclusions.include(who, world.project(), change);
        }));
        return cases;
    }

    private World world() throws Exception {
        int number = organizations.incrementAndGet();
        Owner owner = registerAndLogin("owner-" + number + "@example.com", "Mai Tran");
        var member = member(owner.organizationId(), "member-" + number + "@example.com");
        UUID project = createProject(owner, "dbvault-" + number);
        return new World(owner, SessionPrincipal.of(owner.session()), SessionPrincipal.of(member), project);
    }

    // Every row the Organization owns, in a stable order: what a refused write must leave alone.
    private String snapshot(World world) {
        UUID organization = world.owner().organizationId();
        StringBuilder rows = new StringBuilder(jdbcTemplate.queryForObject(
                "SELECT row_to_json(o)::text FROM organizations o WHERE id = ?", String.class, organization));
        for (String table : jdbcTemplate.queryForList("""
                SELECT table_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND column_name = 'organization_id'
                ORDER BY table_name
                """, String.class)) {
            rows.append('\n').append(table).append(": ").append(jdbcTemplate.queryForObject(
                    "SELECT coalesce(json_agg(t ORDER BY t::text)::text, '[]') FROM " + table + " t WHERE organization_id = ?",
                    String.class, organization));
        }
        return rows.toString();
    }

    private <T> T read(String json, Class<T> type) {
        return JSON.readValue(json, type);
    }

    private UUID category(World world) {
        return categories.create(world.admin(), read("{\"code\":\"COMPLIANCE\",\"displayName\":\"Compliance\","
                + "\"group\":\"OTHER\"}", NewCategoryRequest.class)).id();
    }

    private UUID suggestion(World world) {
        UUID change = change(world);
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO category_suggestions (id, organization_id, project_id, change_id, proposed_code,
                    proposed_name, proposed_group, rationale, status, created_at)
                VALUES (?, ?, ?, ?, 'COMPLIANCE', 'Compliance', 'OTHER', '', 'PENDING_REVIEW', now())
                """, id, world.owner().organizationId(), world.project(), change);
        return id;
    }

    private UUID change(World world) {
        return TestChanges.insert(jdbcTemplate, world.owner().organizationId(), world.project(), 1,
                "feat: add an export", "FEATURE", false, false, null);
    }

    private void vietnamese(World world) {
        releaseLanguages.replace(world.admin(), read("{\"targetLanguages\":[\"en\",\"vi\"]}", ReleaseLanguagesRequest.class));
    }

    private FixedTranslationRequest translation() {
        return read("{\"sourceLanguage\":\"en\",\"targetLanguage\":\"vi\",\"sourceTerm\":\"backup\","
                + "\"targetTerm\":\"bản sao lưu\"}", FixedTranslationRequest.class);
    }

    private UUID github(World world) {
        return sources.create(world.admin(), world.project(),
                read("{\"type\":\"GITHUB\",\"owner\":\"acme\",\"repository\":\"app\"}", IntegrationSourceRequest.class))
                .getId();
    }

    private AutomationRuleRequest slack(World world, String trigger) throws Exception {
        return read(slackRule("Announce", trigger, world.project(), audienceId(world.owner(), "end_user"), "en"),
                AutomationRuleRequest.class);
    }

    private UUID manualRule(World world) throws Exception {
        UUID rule = rules.create(world.admin(), slack(world, "MANUAL")).id();
        rules.enable(world.admin(), rule);
        return rule;
    }

    private ExecuteRuleRequest execute(UUID release) {
        return read("{\"releaseId\":\"" + release + "\",\"requestId\":\"" + UUID.randomUUID() + "\"}",
                ExecuteRuleRequest.class);
    }
}
