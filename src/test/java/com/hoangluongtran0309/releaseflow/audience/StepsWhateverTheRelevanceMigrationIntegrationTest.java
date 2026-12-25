package com.hoangluongtran0309.releaseflow.audience;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V48 on data that existed before it, migrated in a schema of its own (ADR-0035, amended
 * 2026-12-25). It is the first migration that replaces template text somebody may have read, so
 * every column of every audience and language template is compared before and after: only an exact
 * match may differ, and only in its template. The old texts are not written here: they are the
 * ones a real 1.4.0 deployment held, from the golden package.
 */
class StepsWhateverTheRelevanceMigrationIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String SCHEMA = "v48_steps_check";
    private static final String CAPTURED = "/golden/dbvault/1.4.0-revisions/inputs/organization.json";
    private static final List<String> CODES = List.of(AudiencePresets.OPERATOR, AudiencePresets.CONTRIBUTOR,
            AudiencePresets.END_USER, AudiencePresets.SUPPORT);
    // What 1.0.x shipped, before headlines, kinds, and the brief section.
    private static final String FROM_1_0 = """
            - **{{whatChanged}}** ([{{reference}}]({{pullRequestUrl}})){{#narrative}} — {{.}}{{/narrative}}
            {{#whyChanged}}
              - Why: {{.}}
            {{/whyChanged}}
            {{#technicalDetail}}
              - Detail: {{.}}
            {{/technicalDetail}}
            {{#migrationStep}}
              - Migration: {{.}}
            {{/migrationStep}}
            """;
    private static final String PLAIN_FROM_1_0 = "- **{{whatChanged}}**{{#narrative}} — {{.}}{{/narrative}}\n";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void replacesOnlyAPresetsTemplateThatIsExactlyTheOneShipped() throws Exception {
        Map<String, String> old = shippedUntil151();
        try {
            migrate("47");
            Map<UUID, String> expected = new HashMap<>();

            // Every preset as shipped, in both languages, and in a language that falls back to English.
            UUID english = organization("en");
            UUID vietnamese = organization("vi-VN");
            for (String code : CODES) {
                UUID main = audience(english, code, true, old.get(code + "/en"), false);
                expected.put(main, now(code, "en"));
                expected.put(variant(english, main, "vi", old.get(code + "/vi")), now(code, "vi"));
                expected.put(variant(english, main, "fr", old.get(code + "/en")), now(code, "en"));
                UUID other = audience(vietnamese, code, true, old.get(code + "/vi"), false);
                expected.put(other, now(code, "vi"));
                expected.put(variant(vietnamese, other, "en", old.get(code + "/en")), now(code, "en"));
            }

            // One character more, less, or changed is somebody's own text; its untouched language is not.
            UUID edited = organization("en");
            String operator = old.get("operator/en");
            UUID editedMain = audience(edited, "operator", true, operator + " ", false);
            expected.put(variant(edited, editedMain, "vi", old.get("operator/vi")), now("operator", "vi"));
            UUID contributor = audience(edited, "contributor", true, old.get("contributor/en"), false);
            expected.put(contributor, now("contributor", "en"));
            variant(edited, contributor, "vi", old.get("contributor/vi").replace("Lý do", "lý do"));
            audience(edited, "end_user", true, old.get("end_user/en").stripTrailing(), false);
            audience(edited, "support", true, old.get("support/en").replace("\n", "\r\n"), false);

            // What 1.0.x shipped stays, although it was shipped too.
            UUID older = organization("en");
            audience(older, "operator", true, FROM_1_0, false);
            audience(older, "end_user", true, PLAIN_FROM_1_0, false);

            // Custom audiences stay, even word for word the shipped text, and so does a support never reset.
            UUID custom = organization("en");
            UUID dba = audience(custom, "dba", false, operator, false);
            variant(custom, dba, "vi", old.get("operator/vi"));
            audience(custom, "support", false, old.get("support/en"), false);
            // A retired preset is replaced like any other, and stays retired.
            UUID retired = audience(custom, "operator", true, operator, true);
            expected.put(retired, now("operator", "en"));

            Map<UUID, JsonNode> before = rows();

            migrate("48");

            Map<UUID, JsonNode> after = rows();
            assertThat(after.keySet()).isEqualTo(before.keySet());
            assertThat(expected).hasSize(4 * 5 + 3);
            before.forEach((id, row) -> {
                Map<String, JsonNode> wanted = columns(row);
                if (expected.containsKey(id)) {
                    assertThat(row.path("template_body").stringValue()).isNotEqualTo(expected.get(id));
                    wanted.put("template_body", JsonMapper.shared().valueToTree(expected.get(id)));
                }
                assertThat(columns(after.get(id))).as(row.toString()).isEqualTo(wanted);
            });
            assertThat(after.get(retired).path("retired_at").isNull()).isFalse();
        } finally {
            jdbcTemplate.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    // The presets' templates as 1.4.0 held them, keyed by code and language.
    private static Map<String, String> shippedUntil151() throws Exception {
        Map<String, String> templates = new HashMap<>();
        try (InputStream captured = StepsWhateverTheRelevanceMigrationIntegrationTest.class.getResourceAsStream(CAPTURED)) {
            for (JsonNode audience : JsonMapper.shared().readTree(captured).path("audiences").values()) {
                if (audience.path("preset").asBoolean()) {
                    String code = audience.path("code").stringValue();
                    templates.put(code + "/en", audience.path("templateBody").stringValue());
                    templates.put(code + "/vi", audience.path("templateVariants").path("vi").stringValue());
                }
            }
        }
        assertThat(templates).hasSize(8);
        return templates;
    }

    private static String now(String code, String language) {
        return AudiencePresets.find(code, language).orElseThrow().templateBody();
    }

    private static Map<String, JsonNode> columns(JsonNode row) {
        Map<String, JsonNode> columns = new LinkedHashMap<>();
        row.properties().forEach(column -> columns.put(column.getKey(), column.getValue()));
        return columns;
    }

    // Every column of every audience and language template.
    private Map<UUID, JsonNode> rows() {
        Map<UUID, JsonNode> rows = new HashMap<>();
        for (String table : List.of("audience_definitions", "audience_template_variants")) {
            jdbcTemplate.query("SELECT id, to_jsonb(t)::text AS columns FROM " + SCHEMA + "." + table + " t", row -> {
                rows.put(row.getObject("id", UUID.class), JsonMapper.shared().readTree(row.getString("columns")));
            });
        }
        return rows;
    }

    private UUID organization(String language) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".organizations (id, name, created_at, output_language, slug) "
                + "VALUES (?, ?, now(), ?, ?)", id, "Org " + language, language, "org-" + id);
        return id;
    }

    private UUID audience(UUID organization, String code, boolean preset, String template, boolean retired) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".audience_definitions (id, organization_id, code, display_name, "
                        + "communication_intent, template_body, footer_template_body, preset, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, 'Ours.', ?, 'Our footer.', ?, now() - interval '9 days', now() - interval '8 days')",
                id, organization, code, "Our " + code, template, preset);
        if (retired) {
            UUID person = UUID.randomUUID();
            jdbcTemplate.update("INSERT INTO " + SCHEMA + ".app_users (id, organization_id, email, password_hash, display_name, "
                    + "role, created_at) VALUES (?, ?, ?, 'hash', 'Owner', 'ADMIN', now())", person, organization, person + "@example.com");
            // V39's trigger looks its table up by name, at commit.
            new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
                jdbcTemplate.execute("SET LOCAL search_path TO " + SCHEMA);
                jdbcTemplate.update("UPDATE audience_definitions SET retired_at = now(), retired_by = ?, "
                        + "retirer_name = 'Owner' WHERE id = ?", person, id);
            });
        }
        return id;
    }

    private UUID variant(UUID organization, UUID audience, String language, String template) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".audience_template_variants (id, organization_id, audience_id, "
                        + "language, template_body, footer_template_body, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'Our footer.', now() - interval '9 days', now() - interval '8 days')",
                id, organization, audience, language, template);
        return id;
    }

    private void migrate(String target) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }
}
