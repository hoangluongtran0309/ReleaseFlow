package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V43 on data that existed before it, migrated in a schema of its own (ADR-0041, amended
 * 2026-11-30). A reject recorded without a reason stays as it was recorded; every fold accepted
 * afterwards needs one, an update of an old reject included; a decision is one per pair, and an
 * acceptance one per release and tracker change.
 */
class FoldsAfterReleaseMigrationIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String SCHEMA = "v43_folds_after_release_check";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void keepsARejectRecordedWithoutAReasonAndRequiresOneOfEveryAcceptanceAfterIt() {
        try {
            migrate("42");
            UUID organization = organization();
            UUID decider = member(organization);
            UUID project = project(organization);
            UUID release = release(organization, project);
            UUID tracker = change(organization, project, 1);
            UUID code = change(organization, project, 2);
            UUID other = change(organization, project, 3);
            UUID third = change(organization, project, 4);
            UUID laterTracker = change(organization, project, 5);
            // As V35 to V42 recorded a reject: no reason, since none was asked for.
            decide(release, tracker, code, organization, project, decider, "LINKED_KEY", "ACCEPTED", "REJECTED", null);

            migrate("43");

            assertThat(jdbcTemplate.queryForMap("SELECT decision, removal, reason FROM " + SCHEMA
                    + ".release_fold_decisions WHERE tracker_change_id = ?", tracker))
                    .containsEntry("decision", "ACCEPTED").containsEntry("removal", "REJECTED").containsEntry("reason", null);
            assertThat(jdbcTemplate.queryForObject("""
                    SELECT convalidated FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                    WHERE n.nspname = ? AND c.conname = 'release_fold_decisions_acceptance_reason'
                    """, Boolean.class, SCHEMA)).as("added NOT VALID, never validated").isFalse();

            // A new reject without a reason is refused, and so is an update of the old one that gives none.
            assertThatThrownBy(() -> decide(release, laterTracker, code, organization, project, decider, "LINKED_KEY",
                    "ACCEPTED", "REJECTED", null))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_acceptance_reason");
            assertThatThrownBy(() -> jdbcTemplate.update("UPDATE " + SCHEMA + ".release_fold_decisions "
                    + "SET decider_name = 'Someone else' WHERE tracker_change_id = ?", tracker))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_acceptance_reason");
            assertThat(jdbcTemplate.queryForObject("SELECT decider_name FROM " + SCHEMA
                    + ".release_fold_decisions WHERE tracker_change_id = ?", String.class, tracker)).isEqualTo("Mai Tran");

            // What V35 checked still holds over every row.
            assertThatThrownBy(() -> decide(release, laterTracker, code, organization, project, decider, "LINKED_KEY",
                    "DISMISSED", null, "A dismissal takes no reason."))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_removal");
            assertThatThrownBy(() -> decide(release, laterTracker, code, organization, project, decider, "LINKED_KEY",
                    "ACCEPTED", null, "An acceptance names its removal."))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_removal");
            assertThatThrownBy(() -> decide(release, laterTracker, code, organization, project, decider, "GUESSED",
                    "ACCEPTED", "REJECTED", "Why."))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_evidence_known");

            // One decision per pair: a dismissal and a chosen fold of the same tracker change can stand together.
            assertThatCode(() -> decide(release, laterTracker, other, organization, project, decider, "LINKED_KEY",
                    "DISMISSED", null, null)).doesNotThrowAnyException();
            assertThatCode(() -> decide(release, laterTracker, code, organization, project, decider, "CHOSEN",
                    "ACCEPTED", "REJECTED", "Chosen by the reviewer.")).doesNotThrowAnyException();
            // One acceptance per release and tracker change, and the same pair once.
            assertThatThrownBy(() -> decide(release, laterTracker, third, organization, project, decider, "CHOSEN",
                    "ACCEPTED", "EXCLUDED", "A second fold of the same story."))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_one_acceptance");
            assertThatThrownBy(() -> decide(release, laterTracker, other, organization, project, decider, "LINKED_KEY",
                    "DISMISSED", null, null))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("release_fold_decisions_pk");
            assertThatCode(() -> decide(release, laterTracker, third, organization, project, decider, "CHOSEN",
                    "DISMISSED", null, null)).doesNotThrowAnyException();

            // An old reject can be changed only by giving it a reason, which nothing in ReleaseFlow does.
            assertThatCode(() -> jdbcTemplate.update("UPDATE " + SCHEMA + ".release_fold_decisions "
                    + "SET reason = 'Given later.' WHERE tracker_change_id = ?", tracker)).doesNotThrowAnyException();
        } finally {
            jdbcTemplate.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private void decide(UUID release, UUID tracker, UUID code, UUID organization, UUID project, UUID decider,
                        String evidence, String decision, String removal, String reason) {
        jdbcTemplate.update("INSERT INTO " + SCHEMA + ".release_fold_decisions (release_id, tracker_change_id, "
                        + "code_change_id, organization_id, project_id, evidence, issue_key, decision, removal, reason, "
                        + "decided_by, decider_name, decided_at) VALUES (?, ?, ?, ?, ?, ?, 'APP-12', ?, ?, ?, ?, 'Mai Tran', now())",
                release, tracker, code, organization, project, evidence, decision, removal, reason, decider);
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
                + "created_at, updated_at) VALUES (?, ?, ?, 'v1.3.0', 'IN_REVIEW', now(), now())", id, organization, project);
        return id;
    }

    private UUID change(UUID organization, UUID project, int number) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO " + SCHEMA + """
                        .changes (id, organization_id, project_id, pull_request_number, title, author_login, labels,
                            target_branch, merge_commit_sha, merged_at, url, delivery_id, received_at,
                            category, category_display_name, category_group, breaking, needs_review,
                            classification_reasons, classification_source, ai_status, processing_status,
                            changed_file_status, changed_files, review_triggers)
                        VALUES (?, ?, ?, ?, 'feat: add one more thing', 'octocat', '{}', 'main', ?, now(),
                            ?, ?, now(), 'FEATURE', 'Feature', 'FEATURE',
                            false, false, '{"Seeded"}', 'RULES', 'NOT_REQUESTED', 'COMPLETED', 'COLLECTED', '[]', '[]')
                        """,
                id, organization, project, number, "%040d".formatted(number),
                "https://github.com/acme/releaseflow/pull/" + number, UUID.randomUUID()
        );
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
