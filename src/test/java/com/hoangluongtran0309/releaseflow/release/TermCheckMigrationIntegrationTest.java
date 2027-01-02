package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V50 on data that existed before it, migrated in a schema of its own (ADR-0049, amended
 * 2027-01-01). It adds one table and touches nothing else; the database keeps one open check per
 * release and language, and a check's columns agree with its status.
 */
class TermCheckMigrationIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String SCHEMA = "v50_term_checks_check";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void addsATableThatHoldsOneOpenCheckPerReleaseAndLanguage() {
        try {
            migrate("49");
            UUID organization = organization();
            UUID member = member(organization);
            UUID project = project(organization);
            UUID release = release(organization, project);
            List<Map<String, Object>> columns = columns();
            Map<String, Object> before = jdbcTemplate.queryForMap("SELECT * FROM " + SCHEMA + ".releases");

            migrate("50");

            assertThat(columns()).as("no existing column changes").isEqualTo(columns);
            assertThat(jdbcTemplate.queryForMap("SELECT * FROM " + SCHEMA + ".releases")).isEqualTo(before);

            UUID first = ask(release, organization, project, member, "vi");
            refused(() -> ask(release, organization, project, member, "vi"), "release_term_checks_one_running");
            ask(release, organization, project, member, "de");
            set(first, "status = 'RUNNING', claimed_at = now(), ai_provider = 'openai', ai_model = 'gpt-test'");
            refused(() -> ask(release, organization, project, member, "vi"), "release_term_checks_one_running");

            refused(() -> set(first, "claimed_at = NULL"), "release_term_checks_claim");
            refused(() -> set(first, "status = 'SUCCEEDED', completed_at = now()"), "release_term_checks_state");
            refused(() -> set(first, "status = 'FAILED', completed_at = now()"), "release_term_checks_state");
            refused(() -> set(first, "status = 'FAILED', completed_at = now(), failure_code = 'NO_IDEA'"),
                    "release_term_checks_failure_known");
            refused(() -> set(first, "status = 'FAILED', completed_at = now(), failure_code = 'HTTP_STATUS'"),
                    "release_term_checks_http_status");
            refused(() -> set(first, "status = 'FAILED', completed_at = now(), failure_code = 'TIMEOUT', "
                    + "failure_http_status = 500"), "release_term_checks_http_status");
            refused(() -> set(first, "ai_provider = 'somebody'"), "release_term_checks_provider_known");
            refused(() -> set(first, "input_hash = 'x'"), "release_term_checks_input_hash_hex");
            refused(() -> set(first, "target_language = 'en'"), "release_term_checks_languages_differ");
            set(first, "status = 'SUCCEEDED', completed_at = now(), terms = '{}', left_out = '[]', input_tokens = 1, output_tokens = 1");
            // A finished check leaves room for another, and both stay.
            UUID second = ask(release, organization, project, member, "vi");
            set(second, "status = 'FAILED', completed_at = now(), failure_code = 'STALLED'");
            ask(release, organization, project, member, "vi");

            // A check belongs to its release, in its own Organization.
            UUID stranger = UUID.randomUUID();
            assertThatThrownBy(() -> ask(release, stranger, project, member, "fr"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM " + SCHEMA + ".release_term_checks", Integer.class))
                    .isEqualTo(4);
            jdbcTemplate.update("DELETE FROM " + SCHEMA + ".releases WHERE id = ?", release);
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM " + SCHEMA + ".release_term_checks", Integer.class))
                    .isZero();
        } finally {
            jdbcTemplate.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private static void refused(Runnable write, String constraint) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    private void set(UUID check, String assignments) {
        jdbcTemplate.update("UPDATE " + SCHEMA + ".release_term_checks SET " + assignments + " WHERE id = ?", check);
    }

    private UUID ask(UUID release, UUID organization, UUID project, UUID member, String language) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".release_term_checks (id, organization_id, project_id, release_id, "
                        + "source_language, target_language, status, input_hash, text_count, estimated_tokens, requested_by, "
                        + "requester_name, requested_at) VALUES (?, ?, ?, ?, 'en', ?, 'PENDING', ?, 44, 4300, ?, 'Mai Tran', now())",
                id, organization, project, release, language, "a".repeat(64), member);
        return id;
    }

    // Every column of every table but the new one.
    private List<Map<String, Object>> columns() {
        return jdbcTemplate.queryForList("""
                SELECT table_name, column_name, data_type, is_nullable, column_default FROM information_schema.columns
                WHERE table_schema = ? AND table_name NOT IN ('release_term_checks', 'flyway_schema_history')
                ORDER BY table_name, ordinal_position
                """, SCHEMA);
    }

    private UUID organization() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".organizations (id, name, created_at, output_language, slug) "
                + "VALUES (?, 'dbvault', now(), 'en', 'dbvault')", id);
        return id;
    }

    private UUID member(UUID organization) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".app_users (id, organization_id, email, password_hash, display_name, "
                + "role, created_at) VALUES (?, ?, 'lead@dbvault.test', 'x', 'Mai Tran', 'ADMIN', now())", id, organization);
        return id;
    }

    private UUID project(UUID organization) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".projects (id, organization_id, name, created_at) "
                + "VALUES (?, ?, 'dbvault', now())", id, organization);
        return id;
    }

    private UUID release(UUID organization, UUID project) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".releases (id, organization_id, project_id, version, status, "
                + "created_at, updated_at) VALUES (?, ?, ?, 'v1.3.0', 'DRAFT', now(), now())", id, organization, project);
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
