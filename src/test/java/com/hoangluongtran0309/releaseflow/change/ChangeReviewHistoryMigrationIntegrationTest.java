package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V45 on data that existed before it, migrated in a schema of its own (ADR-0048). Every reviewed
 * change gets one row recorded before history began, copied from the change as it stands, under its
 * latest review, with no origin guessed; an unreviewed change gets none. V45 writes nothing else: the
 * changes, the releases, their decisions, and their notes, an approved and a published release's
 * included, are the same row for row.
 */
class ChangeReviewHistoryMigrationIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String SCHEMA = "v45_change_review_history_check";
    private static final OffsetDateTime REVIEWED_AT = OffsetDateTime.of(2026, 11, 3, 9, 14, 0, 0, ZoneOffset.UTC);
    private static final List<String> UNTOUCHED = List.of(
            "changes", "releases", "release_changes", "release_change_reviews", "release_audience_notes");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void recordsEachReviewedChangeAsItStoodWhenHistoryBegan() {
        try {
            migrate("44");
            Seed seed = new TransactionTemplate(transactionManager).execute(status -> {
                // Triggers name their tables without a schema, so the rows are written with the
                // migrated schema first on the search path, as V44 would have checked them.
                jdbcTemplate.execute("SET LOCAL search_path TO " + SCHEMA);
                return seed();
            });
            Map<String, String> before = snapshot();

            migrate("45");

            assertThat(snapshot()).as("V45 writes to no other table").isEqualTo(before);
            assertThat(jdbcTemplate.queryForList("SELECT change_id FROM " + SCHEMA + ".change_reviews", UUID.class))
                    .containsExactlyInAnyOrder(seed.approved(), seed.published());
            assertThat(jdbcTemplate.queryForMap("SELECT * FROM " + SCHEMA + ".change_reviews WHERE change_id = ?",
                    seed.approved()))
                    .containsEntry("organization_id", seed.organization())
                    .containsEntry("project_id", seed.project())
                    .containsEntry("reviewer_id", seed.reviewer())
                    .containsEntry("reviewer_name", "Mai Tran")
                    .containsEntry("origin", "RECORDED_BEFORE_HISTORY")
                    .containsEntry("release_id", null)
                    .containsEntry("release_version", null)
                    .containsEntry("decision", null)
                    .containsEntry("note", null)
                    .containsEntry("folded_change_id", null)
                    .containsEntry("category", "FIX")
                    .containsEntry("category_display_name", "Fix")
                    .containsEntry("category_group", "FIX")
                    .containsEntry("breaking", true)
                    .containsEntry("security", true)
                    .containsEntry("corrected", null);
            assertThat(jdbcTemplate.queryForObject("SELECT reviewed_at = ? FROM " + SCHEMA
                    + ".change_reviews WHERE change_id = ?", Boolean.class, REVIEWED_AT, seed.approved())).isTrue();
            assertThat(jdbcTemplate.queryForMap("SELECT origin, category, breaking, security, reviewer_name FROM " + SCHEMA
                    + ".change_reviews WHERE change_id = ?", seed.published()))
                    .containsEntry("origin", "RECORDED_BEFORE_HISTORY").containsEntry("category", "FEATURE")
                    .containsEntry("breaking", false).containsEntry("security", false)
                    .containsEntry("reviewer_name", "Mai Tran");
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM " + SCHEMA + ".change_reviews WHERE change_id = ?",
                    Long.class, seed.unreviewed())).isZero();

            // A copied row is history like any other: never changed, never removed.
            assertThatThrownBy(() -> jdbcTemplate.update("UPDATE " + SCHEMA + ".change_reviews SET reviewer_name = 'Someone else'"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("append-only");
            assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM " + SCHEMA + ".change_reviews"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("append-only");
        } finally {
            jdbcTemplate.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    private record Seed(UUID organization, UUID project, UUID reviewer, UUID approved, UUID published, UUID unreviewed) {
    }

    // A change reviewed into an approved release, one into a published release, and one never reviewed.
    private Seed seed() {
        UUID organization = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO organizations (id, name, created_at, output_language, slug) "
                + "VALUES (?, 'dbvault', now(), 'en', 'dbvault')", organization);
        UUID reviewer = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at) "
                + "VALUES (?, ?, 'lead@dbvault.test', 'x', 'Mai Tran', 'ADMIN', now())", reviewer, organization);
        UUID project = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO projects (id, organization_id, name, created_at) VALUES (?, ?, 'dbvault', now())",
                project, organization);
        UUID audience = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO audience_definitions (id, organization_id, code, display_name, communication_intent, "
                + "template_body, preset, created_at, updated_at) VALUES (?, ?, 'developers', 'Developers', 'What changed.', "
                + "'{{#changes}}- {{title}}\n{{/changes}}', false, now(), now())", audience, organization);

        UUID approved = change(organization, project, 1);
        UUID published = change(organization, project, 2);
        UUID unreviewed = change(organization, project, 3);
        // As reviews left them before V45: one corrected to a breaking security fix, one confirmed.
        jdbcTemplate.update("UPDATE changes SET category = 'FIX', category_display_name = 'Fix', category_group = 'FIX', "
                + "breaking = true, security = true, classification_source = 'HUMAN', reviewed_by = ?, "
                + "reviewer_name = 'Mai Tran', reviewed_at = ? WHERE id = ?", reviewer, REVIEWED_AT, approved);
        jdbcTemplate.update("UPDATE changes SET reviewed_by = ?, reviewer_name = 'Mai Tran', reviewed_at = ? WHERE id = ?",
                reviewer, REVIEWED_AT.plusMinutes(5), published);

        UUID approvedRelease = release(organization, project, reviewer, audience, "v1.3.0", approved);
        UUID publishedRelease = release(organization, project, reviewer, audience, "v1.2.0", published);
        jdbcTemplate.update("UPDATE releases SET status = 'PUBLISHED', published_at = now(), published_by = ?, "
                + "publisher_name = 'Mai Tran' WHERE id = ?", reviewer, publishedRelease);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM releases WHERE id = ?", String.class, approvedRelease))
                .isEqualTo("APPROVED");
        return new Seed(organization, project, reviewer, approved, published, unreviewed);
    }

    // A release of one change, decided with a note, approved, and with its note written.
    private UUID release(UUID organization, UUID project, UUID reviewer, UUID audience, String version, UUID change) {
        UUID release = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO releases (id, organization_id, project_id, version, status, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, 'DRAFT', now(), now())", release, organization, project, version);
        jdbcTemplate.update("INSERT INTO release_changes (release_id, change_id, organization_id, project_id, added_at) "
                + "VALUES (?, ?, ?, ?, now())", release, change, organization, project);
        jdbcTemplate.update("UPDATE releases SET status = 'IN_REVIEW' WHERE id = ?", release);
        jdbcTemplate.update("INSERT INTO release_change_reviews (release_id, change_id, organization_id, project_id, action, "
                        + "reviewer_id, reviewer_name, note, decided_at) VALUES (?, ?, ?, ?, 'EDIT', ?, 'Mai Tran', "
                        + "'Checked with the docs team.', ?)", release, change, organization, project, reviewer, REVIEWED_AT);
        jdbcTemplate.update("UPDATE releases SET status = 'APPROVED', approved_at = now(), approved_by = ?, "
                + "approver_name = 'Mai Tran' WHERE id = ?", reviewer, release);
        jdbcTemplate.update("INSERT INTO release_audience_notes (id, release_id, organization_id, project_id, audience_id, "
                        + "audience_code, audience_name, language, template_body_snapshot, content, auto_rerender, created_at, "
                        + "updated_at) VALUES (?, ?, ?, ?, ?, 'developers', 'Developers', 'en', '{{#changes}}- {{title}}\n{{/changes}}', "
                        + "'- feat: add one more thing\n', true, now(), now())",
                UUID.randomUUID(), release, organization, project, audience);
        return release;
    }

    // Every row of each table V45 must leave alone, as PostgreSQL prints it, so arrays and JSON compare by value.
    private Map<String, String> snapshot() {
        return UNTOUCHED.stream().collect(Collectors.toMap(Function.identity(), table -> jdbcTemplate.queryForObject(
                "SELECT coalesce(string_agg(t::text, E'\\n' ORDER BY t::text), '') FROM " + SCHEMA + "." + table + " t",
                String.class)));
    }

    private UUID change(UUID organization, UUID project, int number) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO changes (id, organization_id, project_id, pull_request_number, title, author_login, labels,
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
