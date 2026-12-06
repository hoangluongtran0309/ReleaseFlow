package com.hoangluongtran0309.releaseflow.translation;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V44 on data that existed before it, migrated in a schema of its own (ADR-0036, amended
 * 2026-11-30, #126). Nothing is backfilled: a job and a note recorded before V44 keep no counts,
 * so they read as they always have. From V44 on a count goes only with a glossary outcome, an
 * applied glossary counts no text without it, and a note's two counts go together.
 */
class GlossaryCountsMigrationIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String SCHEMA = "v44_glossary_counts_check";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    private TransactionTemplate transactions;

    @Autowired
    void transactions(PlatformTransactionManager transactionManager) {
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void keepsWhatCameBeforeUncountedAndChecksEveryCountAfter() {
        try {
            migrate("43");
            UUID[] rows = inSchema(() -> {
                UUID organization = organization();
                UUID author = member(organization);
                UUID project = project(organization);
                UUID change = change(organization, project);
                UUID audience = audience(organization);
                UUID release = release(organization, project, author);
                UUID fellBack = job(organization, project, change, "glossary_answer_untranslated");
                UUID applied = job(organization, project, change, "applied");
                UUID none = job(organization, project, change, null);
                UUID note = note(release, organization, project, audience);
                return new UUID[]{fellBack, applied, none, note};
            });
            UUID fellBack = rows[0];
            UUID applied = rows[1];
            UUID none = rows[2];
            UUID note = rows[3];

            migrate("44");

            assertThat(jdbcTemplate.queryForList("SELECT glossary_texts_without FROM " + SCHEMA + ".translation_jobs",
                    Integer.class)).as("nothing backfilled").containsOnlyNulls().hasSize(3);
            assertThat(jdbcTemplate.queryForMap("SELECT glossary_texts, glossary_texts_without FROM " + SCHEMA
                    + ".release_audience_notes WHERE id = ?", note))
                    .containsEntry("glossary_texts", null).containsEntry("glossary_texts_without", null);

            // A job counts the texts without its glossary only beside an outcome that says so.
            assertThatCode(() -> job(fellBack, 1)).doesNotThrowAnyException();
            assertThatCode(() -> job(applied, 0)).doesNotThrowAnyException();
            assertThatThrownBy(() -> job(applied, 1)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("translation_jobs_glossary_texts_without_counted");
            assertThatThrownBy(() -> job(none, 0)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("translation_jobs_glossary_texts_without_counted");
            assertThatThrownBy(() -> job(fellBack, -1)).isInstanceOf(DataIntegrityViolationException.class);

            // A note's two counts go together, the one within the other, beside a status that has them.
            assertThatCode(() -> note(note, "NOT_APPLIED", "glossary_answer_untranslated", 17, 1)).doesNotThrowAnyException();
            assertThatCode(() -> note(note, "APPLIED", null, 17, 0)).doesNotThrowAnyException();
            for (Object[] refused : new Object[][]{
                    {"NOT_APPLIED", "glossary_answer_untranslated", 17, null},
                    {"NOT_APPLIED", "glossary_answer_untranslated", 17, 18},
                    {"APPLIED", null, 17, 1},
                    {"PENDING", null, 17, 0},
                    {"NONE", null, 0, 0}}) {
                assertThatThrownBy(() -> note(note, (String) refused[0], (String) refused[1], (Integer) refused[2],
                        (Integer) refused[3]))
                        .as("%s %s of %s", refused[0], refused[3], refused[2])
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("release_audience_notes_glossary_texts_counted");
            }
            // A revision is held to the same rule as its note.
            assertThat(constraint("release_note_revisions_glossary_texts_counted"))
                    .isEqualTo(constraint("release_audience_notes_glossary_texts_counted"));
        } finally {
            jdbcTemplate.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private String constraint(String name) {
        return jdbcTemplate.queryForObject("""
                SELECT pg_get_constraintdef(c.oid) FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                WHERE n.nspname = ? AND c.conname = ?
                """, String.class, SCHEMA, name);
    }

    private void job(UUID job, Integer textsWithout) {
        inSchema(() -> jdbcTemplate.update("UPDATE translation_jobs SET glossary_texts_without = ? WHERE id = ?",
                textsWithout, job));
    }

    private void note(UUID note, String status, String reason, Integer texts, Integer textsWithout) {
        inSchema(() -> jdbcTemplate.update("UPDATE release_audience_notes SET glossary_status = ?, glossary_reason = ?, "
                + "glossary_texts = ?, glossary_texts_without = ? WHERE id = ?", status, reason, texts, textsWithout, note));
    }

    // The schema's triggers name their tables without a schema, as Flyway runs them; the test
    // writes in one transaction whose search path is the schema, so they find its rows.
    private <T> T inSchema(Supplier<T> work) {
        return transactions.execute(status -> {
            jdbcTemplate.execute("SET LOCAL search_path TO " + SCHEMA);
            return work.get();
        });
    }

    private UUID organization() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO organizations (id, name, created_at, output_language, slug) "
                + "VALUES (?, 'dbvault', now(), 'en', 'dbvault')", id);
        return id;
    }

    private UUID member(UUID organization) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, "
                + "created_at) VALUES (?, ?, 'lead@dbvault.test', 'x', 'Mai Tran', 'ADMIN', now())", id, organization);
        return id;
    }

    private UUID project(UUID organization) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO projects (id, organization_id, name, created_at) VALUES (?, ?, 'dbvault', now())",
                id, organization);
        return id;
    }

    private UUID change(UUID organization, UUID project) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO changes (id, organization_id, project_id, pull_request_number, title, author_login, labels,
                    target_branch, merge_commit_sha, merged_at, url, delivery_id, received_at,
                    category, category_display_name, category_group, breaking, needs_review,
                    classification_reasons, classification_source, ai_status, processing_status,
                    changed_file_status, changed_files, review_triggers)
                VALUES (?, ?, ?, 79, 'feat: add a backup command', 'octocat', '{}', 'main', ?, now(),
                    'https://github.com/acme/dbvault/pull/79', ?, now(), 'FEATURE', 'Feature', 'FEATURE',
                    false, false, '{"Seeded"}', 'RULES', 'NOT_REQUESTED', 'COMPLETED', 'COLLECTED', '[]', '[]')
                """, id, organization, project, "0".repeat(40), UUID.randomUUID());
        return id;
    }

    private UUID audience(UUID organization) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO audience_definitions (id, organization_id, code, display_name, "
                + "communication_intent, template_body, preset, created_at, updated_at) "
                + "VALUES (?, ?, 'end_user', 'End user', '', '- {{whatChanged}}', true, now(), now())", id, organization);
        return id;
    }

    private UUID release(UUID organization, UUID project, UUID approver) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO releases (id, organization_id, project_id, version, status, created_at, "
                + "updated_at, approved_at, approved_by, approver_name) "
                + "VALUES (?, ?, ?, 'v1.4.2', 'APPROVED', now(), now(), now(), ?, 'Mai Tran')", id, organization, project,
                approver);
        return id;
    }

    // A job as V43 left it: five texts, one outcome, no count.
    private UUID job(UUID organization, UUID project, UUID change, String outcome) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO translation_jobs (id, organization_id, project_id, change_id, source_language,
                    target_language, input_hash, input, output, status, attempts, next_attempt_at, created_at,
                    completed_at, context, glossary_version, glossary_outcome)
                VALUES (?, ?, ?, ?, 'en', 'vi', ?, '{"a":"1","b":"2","c":"3","d":"4","e":"5"}'::jsonb, '{}'::jsonb,
                    'SUCCEEDED', 1, now(), now(), now(), '', ?, ?)
                """, id, organization, project, change, UUID.randomUUID().toString().replace("-", ""),
                outcome == null ? "" : "v1", outcome);
        return id;
    }

    // A note as V43 left it: its glossary not applied, and no count.
    private UUID note(UUID release, UUID organization, UUID project, UUID audience) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO release_audience_notes (id, release_id, organization_id, project_id, audience_id, "
                        + "audience_code, audience_name, language, template_body_snapshot, content, auto_rerender, "
                        + "translation_status, glossary_status, glossary_reason, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'end_user', 'End user', 'vi', '- {{whatChanged}}', '# v1.4.2', true, "
                        + "'READY', 'NOT_APPLIED', 'glossary_answer_untranslated', now(), now())",
                id, release, organization, project, audience);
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
