package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationResult;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import com.hoangluongtran0309.releaseflow.support.TestChanges;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #111, part (a): every active audience's narrative of a change beside its evidence on the Review
 * tab. Review evidence only, read from what the page already holds.
 */
class ReleaseNarrativesPanelIntegrationTest extends PostgreSqlIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        jdbcTemplate.execute("TRUNCATE release_term_checks, change_reviews, release_note_revisions, public_changelog_entry_revisions, public_changelog_entries, automation_action_runs, automation_runs, automation_publish_jobs, automation_rule_actions, automation_rules, translation_jobs, release_audience_notes, release_change_reviews, release_notes, release_changes, linked_issue_reads, release_linked_issues, release_fold_decisions, releases");
        // A retired audience names who retired it, so it is let go before its people are.
        jdbcTemplate.update("DELETE FROM audience_status_changes");
        jdbcTemplate.update("UPDATE audience_definitions SET retired_at = NULL, retired_by = NULL, retirer_name = NULL");
        jdbcTemplate.update("DELETE FROM changes");
        jdbcTemplate.update("DELETE FROM projects");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void everyActiveAudiencesNarrativeStandsBesideTheEvidenceWithEveryFileInReach() throws Exception {
        Owner owner = registerAndLogin();
        addAudience(owner, "dba", "Database administrators");
        addAudience(owner, "leadership", "Leadership");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 74,
                "feat: add a limit to the backups endpoint", "FEATURE", false, false, null);
        // Five narratives: one with a sentence left out, one that is not for its audience; leadership has none.
        TestChanges.summarize(jdbcTemplate, change, "The backups endpoint takes ?limit=N.", """
                {"operator":{"relevance":"FULL","headline":"Backups list in pages.","body":"Set ?limit=N."},
                 "contributor":{"relevance":"FULL","headline":"","body":"The endpoint takes ?limit=N.",
                                "leftOut":"No changes are needed in your code."},
                 "end_user":{"relevance":"BRIEF","headline":"Recent backups load faster in the console.","body":""},
                 "support":{"relevance":"NONE","headline":"","body":""},
                 "dba":{"relevance":"FULL","headline":"","body":"Large backup lists come back in pages."}}""");
        List<String> files = new ArrayList<>();
        IntStream.rangeClosed(1, 24).forEach(n -> files.add("{\"path\":\"src/api/File%02d.java\",\"kind\":\"MODIFIED\"}".formatted(n)));
        jdbcTemplate.update("UPDATE changes SET changed_files = ?::jsonb WHERE id = ?", "[" + String.join(",", files) + "]", change);
        describe(change, "Adds a limit parameter.");
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        String panel = panel(page, change);
        assertThat(panel).contains("Narratives (4 of 6)")
                .contains("A claim that only one narrative makes, or that neither the description nor a changed file supports, deserves a second look.")
                .contains("The backups endpoint takes ?limit=N.")
                .contains("Changed files (24)")
                .contains("Show 14 more")
                .contains("href=\"/changes?project=" + projectId + "#change-" + change + "\"");
        // The first ten paths are listed, the other fourteen in a section that opens in place.
        String moreFiles = panel.substring(panel.indexOf("id=\"narratives-" + change + "-more-files\""));
        String firstFiles = panel.substring(0, panel.indexOf("id=\"narratives-" + change + "-more-files\""));
        IntStream.rangeClosed(1, 10).forEach(n -> assertThat(firstFiles).contains("src/api/File%02d.java".formatted(n)));
        IntStream.rangeClosed(11, 24).forEach(n -> {
            assertThat(firstFiles).doesNotContain("src/api/File%02d.java".formatted(n));
            assertThat(moreFiles).contains("src/api/File%02d.java".formatted(n));
        });
        assertThat(moreFiles).startsWith("id=\"narratives-" + change + "-more-files\"").contains("</details>");

        // One row per active audience, in the order the audiences are listed.
        List<String> codes = JsonPath.read(mockMvc.perform(get("/api/audiences").session(owner.session()))
                .andReturn().getResponse().getContentAsString(), "$[*].code");
        assertThat(codes).hasSize(6);
        List<Integer> positions = codes.stream().map(code -> panel.indexOf("id=\"narrative-" + change + "-" + code + "\"")).toList();
        assertThat(positions).doesNotContain(-1).isSorted();
        // One order in the markup, as on the screen at every size: the evidence, which holds the files
        // and the description, then the audiences.
        assertThat(List.of(panel.indexOf("id=\"narratives-" + change + "-evidence\""),
                panel.indexOf("id=\"narratives-" + change + "-files\""),
                panel.indexOf("id=\"narratives-" + change + "-description\""),
                panel.indexOf("id=\"narratives-" + change + "-audiences\""))).doesNotContain(-1).isSorted();
        // The evidence scrolls on its own beside the narratives, so it has a tab stop and a name.
        assertThat(panel).contains("role=\"region\" tabindex=\"0\" aria-label=\"Evidence for #74\"");

        assertThat(row(panel, change, "operator")).contains("Backups list in pages.").contains("Set ?limit=N.")
                .contains(">Full<").doesNotContain("narrative-missing").doesNotContain("narrative-not-in-note");
        assertThat(row(panel, change, "contributor")).contains("Left out of the note:")
                .contains("<q lang=\"en\">No changes are needed in your code.</q>");
        assertThat(row(panel, change, "end_user")).contains("Recent backups load faster in the console.").contains(">Brief<");
        // Not for its audience: the change is not in that note, so nothing is said about a summary.
        assertThat(row(panel, change, "support")).contains("Not in this audience&#39;s note.")
                .doesNotContain("narrative-missing");
        // No narrative: the note shows the change with its neutral summary, so it is in that note.
        assertThat(row(panel, change, "leadership"))
                .contains("No narrative: the note shows this change with its neutral summary only.")
                .doesNotContain("narrative-not-in-note");

        String vi = panel(page(owner, projectId, releaseId, "vi"), change);
        assertThat(vi).contains("Narrative (4/6)")
                .contains("Nếu một ý chỉ có trong một narrative, hoặc cả mô tả lẫn tệp đã thay đổi đều không cho thấy điều đó, hãy xem lại ý đó.")
                .contains("aria-label=\"Bằng chứng của #74\"")
                .contains("Issue liên kết và lý do cần review trong Hộp thay đổi")
                .contains("Nội dung mỗi audience đọc")
                .contains("Tệp đã thay đổi (24)")
                .contains("Xem thêm 14 tệp")
                .contains("Không có trong note của audience này.")
                .contains("Không có narrative: note chỉ hiển thị thay đổi này với tóm tắt trung lập.")
                .contains("Đã bỏ khỏi note:");
    }

    // Part (b): the passage each narrative rests on, or that the AI named none that is there.
    @Test
    void thePassageStandsUnderItsNarrativeAsPlainText() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 74,
                "feat: add a limit to the backups endpoint", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "The backups endpoint takes ?limit=N.", """
                {"operator":{"relevance":"FULL","headline":"","body":"Set ?limit=N.","evidence":"adds <b>`?limit=N`</b>"},
                 "end_user":{"relevance":"FULL","headline":"","body":"Backups load faster in the console.","evidence":""},
                 "contributor":{"relevance":"FULL","headline":"","body":"The endpoint takes ?limit=N."}}""");
        UUID before = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 75,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, before, "Tables export as CSV.", "{\"operator\":\"Watch the export queue.\"}");
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        String panel = panel(page, change);
        assertThat(panel).contains("A passage the AI quoted shows where it looked, not that the narrative is right.");
        assertThat(row(panel, change, "operator")).contains("Quoted by the AI:")
                .contains("<q lang=\"\">adds &lt;b&gt;`?limit=N`&lt;/b&gt;</q>").doesNotContain("narrative-evidence-missing");
        assertThat(row(panel, change, "end_user"))
                .contains("The AI quoted no passage that is in what it was sent. Check this narrative against the change.")
                .doesNotContain("Quoted by the AI:");
        assertThat(row(panel, change, "contributor")).doesNotContain("narrative-evidence");
        assertThat(panel(page, before)).doesNotContain("narrative-evidence").doesNotContain("A passage the AI quoted");

        assertThat(panel(page(owner, projectId, releaseId, "vi"), change)).contains("AI trích dẫn:")
                .contains("AI không trích được đoạn nào có trong dữ liệu đã nhận. Hãy đối chiếu narrative này với thay đổi.")
                .contains("Đoạn AI trích cho thấy AI đã dựa vào đâu, không có nghĩa là narrative đúng.");
    }

    @Test
    void evidenceAndNarrativesAreShownAsPlainText() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Adds <i>export</i> and **CSV**.", """
                {"operator":{"relevance":"FULL","headline":"<b>Bold</b> [docs](https://example.com)",
                             "body":"<script>alert(1)</script> **strong** `code`"}}""");
        jdbcTemplate.update("UPDATE changes SET changed_files = ?::jsonb WHERE id = ?",
                "[{\"path\":\"src/<img src=x>&'.java\",\"kind\":\"ADDED\"}]", change);
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        // A path may break after each "/": that <wbr> is the only markup in it.
        assertThat(markup(page, change)).contains("src/<wbr>&lt;img src=x&gt;&amp;&#39;.java");
        String panel = panel(page, change);
        assertThat(panel).contains("Adds &lt;i&gt;export&lt;/i&gt; and **CSV**.")
                .contains("&lt;b&gt;Bold&lt;/b&gt; [docs](https://example.com)")
                .contains("&lt;script&gt;alert(1)&lt;/script&gt; **strong** `code`")
                .contains("src/&lt;img src=x&gt;&amp;&#39;.java")
                .doesNotContain("<script>").doesNotContain("<b>Bold").doesNotContain("<img src=x>")
                .doesNotContain("<strong>strong").doesNotContain("href=\"https://example.com\"");
    }

    @Test
    void eachLineIsTrueOfWhatTheNoteWillShow() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        // Breaking: in every note, so "none" reads as brief and the change is in the operator's note.
        UUID breaking = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat!: rename the export setting", "FEATURE", true, false, owner.userId());
        TestChanges.summarize(jdbcTemplate, breaking, "Renames EXPORT_DIR.", """
                {"operator":{"relevance":"NONE","headline":"","body":""}}""");
        // No summary and no narrative: the note shows the change under its title.
        UUID bare = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "fix: handle empty tables", "FIX", false, false, null);
        jdbcTemplate.update("UPDATE changes SET changed_file_status = 'UNAVAILABLE', changed_files = NULL WHERE id = ?", bare);
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        String breakingPanel = panel(page, breaking);
        assertThat(row(breakingPanel, breaking, "operator")).contains(">Brief<").doesNotContain("narrative-not-in-note");
        assertThat(breakingPanel).contains("No changed files were reported.");
        String barePanel = panel(page, bare);
        assertThat(row(barePanel, bare, "operator"))
                .contains("No narrative and no summary: the note shows this change under its title.")
                .doesNotContain("narrative-not-in-note");
        assertThat(barePanel).contains(">Changed files<").contains("The changed files could not be listed.")
                .doesNotContain("Changed files (0)");
        // In Vietnamese, the same two lines.
        String vi = page(owner, projectId, releaseId, "vi");
        assertThat(panel(vi, breaking)).contains("Không có tệp nào được báo là đã thay đổi.");
        assertThat(row(panel(vi, bare), bare, "operator")).contains("Không có narrative lẫn tóm tắt: note dùng tiêu đề của thay đổi này.");
    }

    @Test
    void aPersonsEditIsNamedAndARetiredAudienceIsNotListed() throws Exception {
        Owner owner = registerAndLogin();
        UUID dba = addAudience(owner, "dba", "Database administrators");
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", """
                {"operator":{"relevance":"FULL","headline":"","body":"Watch the queue.",
                             "leftOut":"No operational changes are required."},
                 "dba":{"relevance":"FULL","headline":"","body":"Exports read replicas."}}""");
        mockMvc.perform(post("/api/audiences/{id}/retire", dba).session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        UUID releaseId = inReview(owner, projectId);

        mockMvc.perform(put(releaseApi(projectId, releaseId) + "/changes/{changeId}/summary", change)
                        .session(owner.session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"whatChanged":"Tables export as CSV.","whyChanged":"","technicalDetail":"","migrationStep":"",
                                 "narratives":{"operator":"Watch the export queue."}}"""))
                .andExpect(status().isOk());

        String panel = panel(page(owner, projectId, releaseId, "en"), change);
        assertThat(panel).contains("Narratives (1 of 4)").contains("Written by Mai Tran").contains("Watch the export queue.")
                .doesNotContain("narrative-left-out")
                .doesNotContain("id=\"narrative-" + change + "-dba\"").doesNotContain("Exports read replicas.");
    }

    @Test
    void aLongFileListIsCutAtAHundredAndSaysSoBeforeAnyPath() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        UUID longList = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: move every service to the new client", "FEATURE", false, false, null);
        UUID hundred = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 2,
                "feat: move a hundred services", "FEATURE", false, false, null);
        files(longList, 999);
        files(hundred, 100);
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        String panel = panel(page, longList);
        // The heading counts every file; the line says the list is cut before the first path,
        // outside the section that opens in place.
        assertThat(panel).contains("Changed files (999)").contains("Show 90 more");
        String cut = "Showing 100 of 999 files.";
        assertThat(panel).contains("href=\"/projects/" + projectId + "/changes/" + longList + "/files\">See all 999 files</a>");
        assertThat(panel.indexOf(cut)).isNotNegative()
                .isLessThan(panel.indexOf("src/Service000.java"))
                .isLessThan(panel.indexOf("id=\"narratives-" + longList + "-more-files\""));
        assertThat(panel).contains("src/Service099.java").doesNotContain("src/Service100.java")
                .doesNotContain("src/Service998.java");
        assertThat(panel.split("src/Service", -1)).hasSize(101);
        assertThat(panel(page(owner, projectId, releaseId, "vi"), longList))
                .contains("Đang hiển thị 100 trong số 999 tệp.").contains("Xem tất cả 999 tệp");

        // A hundred files are all listed, and nothing says the list is cut.
        String whole = panel(page, hundred);
        assertThat(whole).contains("Changed files (100)").contains("Show 90 more").contains("src/Service099.java")
                .doesNotContain("files-cut").doesNotContain("Showing").doesNotContain("See all");
    }

    @Test
    void theLabelCountsNarrativesWithWordsInThem() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        String words = "{\"relevance\":\"FULL\",\"headline\":\"\",\"body\":\"Tables export as CSV.\"}";
        UUID all = change(owner, projectId, 1, """
                {"operator":%1$s,"contributor":%1$s,"end_user":%1$s,
                 "support":{"relevance":"BRIEF","headline":"CSV export.","body":""}}""".formatted(words));
        UUID none = change(owner, projectId, 2, "{\"operator\":{\"relevance\":\"NONE\",\"headline\":\"\",\"body\":\"\"}}");
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        assertThat(panel(page, all)).contains("Narratives (4 of 4)");
        assertThat(panel(page, none)).contains("Narratives (0 of 4)");
    }

    @Test
    void theDescriptionIsFoldedPlainTextAndCutWhenLong() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        UUID missing = change(owner, projectId, 1, "{}");
        UUID markup = change(owner, projectId, 2, "{}");
        UUID exact = change(owner, projectId, 3, "{}");
        UUID longer = change(owner, projectId, 4, "{}");
        describe(missing, "  ");
        describe(markup, "Adds <script>alert(1)</script> **now**.");
        describe(exact, "a".repeat(3999) + "Z");
        describe(longer, "a".repeat(3999) + "😀" + "TAIL");
        UUID releaseId = inReview(owner, projectId);

        String page = page(owner, projectId, releaseId, "en");
        String cut = "Showing the first 4,000 characters; the Change Inbox has the whole description.";
        assertThat(panel(page, missing)).contains("This change has no description.").doesNotContain("-description\"");
        assertThat(panel(page, markup)).contains("<details class=\"mt-3\" id=\"narratives-" + markup + "-description\">")
                .contains("Adds &lt;script&gt;alert(1)&lt;/script&gt; **now**.").doesNotContain("<script>").doesNotContain(cut);
        assertThat(panel(page, exact)).contains("aZ<").doesNotContain(cut);
        assertThat(panel(page, longer)).contains("a😀<").contains(cut).doesNotContain("TAIL");
        String vi = page(owner, projectId, releaseId, "vi");
        assertThat(panel(vi, missing)).contains("Thay đổi này không có mô tả.");
        assertThat(panel(vi, longer)).contains("Đang hiển thị 4.000 ký tự đầu; Hộp thay đổi có toàn bộ mô tả.");
    }

    // The files and the description come from the change the page already read.
    @Test
    void aLongChangeCostsThePageNoExtraQuery() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        UUID change = change(owner, projectId, 1, "{}");
        describe(change, null);
        UUID releaseId = inReview(owner, projectId);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            page(owner, projectId, releaseId, "en");
            statistics.clear();
            page(owner, projectId, releaseId, "en");
            long bare = statistics.getPrepareStatementCount();
            files(change, 999);
            describe(change, "word ".repeat(2000));
            statistics.clear();
            assertThat(panel(page(owner, projectId, releaseId, "en"), change)).contains("Changed files (999)");

            assertThat(bare).isPositive();
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(bare);
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private UUID change(Owner owner, UUID projectId, int number, String narratives) {
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, number,
                "feat: add table export " + number, "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", narratives);
        return change;
    }

    private void describe(UUID change, String description) {
        jdbcTemplate.update("UPDATE changes SET description = ? WHERE id = ?", description, change);
    }

    private void files(UUID change, int count) {
        List<String> files = new ArrayList<>();
        IntStream.range(0, count).forEach(n -> files.add("{\"path\":\"src/Service%03d.java\",\"kind\":\"MODIFIED\"}".formatted(n)));
        jdbcTemplate.update("UPDATE changes SET changed_files = ?::jsonb WHERE id = ?", "[" + String.join(",", files) + "]", change);
    }

    @Test
    void aDraftHasNoPanel() throws Exception {
        Owner owner = registerAndLogin();
        UUID projectId = createProject(owner);
        UUID change = TestChanges.insert(jdbcTemplate, owner.organizationId(), projectId, 1,
                "feat: add table export", "FEATURE", false, false, null);
        TestChanges.summarize(jdbcTemplate, change, "Tables export as CSV.", "{\"operator\":\"Watch the queue.\"}");
        UUID releaseId = createDraft(owner, projectId);
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/changes").session(owner.session()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"allAvailable\":true}")).andExpect(status().isOk());

        assertThat(page(owner, projectId, releaseId, "en")).doesNotContain("id=\"narratives-" + change + "\"");
    }

    private String page(Owner owner, UUID projectId, UUID releaseId, String lang) throws Exception {
        return mockMvc.perform(get("/projects/{p}/releases/{r}", projectId, releaseId).param("lang", lang).session(owner.session()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    // The panel's markup, from its own element to the change's Edit summary that follows it,
    // without the <wbr> a path may break at, so a path reads as one string.
    private static String panel(String page, UUID change) {
        return markup(page, change).replace("<wbr>", "");
    }

    private static String markup(String page, UUID change) {
        int start = page.indexOf("id=\"narratives-" + change + "\"");
        assertThat(start).as("the panel of %s", change).isNotNegative();
        int end = page.indexOf("id=\"summary-" + change + "\"", start);
        return page.substring(start, end);
    }

    private static String row(String panel, UUID change, String code) {
        int start = panel.indexOf("id=\"narrative-" + change + "-" + code + "\"");
        assertThat(start).as("the row for %s", code).isNotNegative();
        return panel.substring(start, panel.indexOf("</li>", start));
    }

    private UUID addAudience(Owner owner, String code, String name) throws Exception {
        String body = mockMvc.perform(post("/api/audiences").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"%s","displayName":"%s","communicationIntent":"Business impact.",
                                 "templateBody":"* {{whatChanged}}{{#narrative}} ({{.}}){{/narrative}}"}""".formatted(code, name)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID inReview(Owner owner, UUID projectId) throws Exception {
        UUID releaseId = createDraft(owner, projectId);
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/changes").session(owner.session()).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"allAvailable\":true}")).andExpect(status().isOk());
        mockMvc.perform(post(releaseApi(projectId, releaseId) + "/request-review").session(owner.session()).with(csrf()))
                .andExpect(status().isOk());
        return releaseId;
    }

    private UUID createDraft(Owner owner, UUID projectId) throws Exception {
        String body = mockMvc.perform(post("/api/projects/{projectId}/releases", projectId)
                        .session(owner.session()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"1.4.0\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID createProject(Owner owner) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects").session(owner.session()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"ReleaseFlow\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }

    private static String releaseApi(UUID projectId, UUID releaseId) {
        return "/api/projects/" + projectId + "/releases/" + releaseId;
    }

    private Owner registerAndLogin() throws Exception {
        RegistrationRequest request = new RegistrationRequest();
        request.setOrganizationName("owner@example.com");
        request.setDisplayName("Mai Tran");
        request.setEmail("owner@example.com");
        request.setPassword("owner-password");
        RegistrationResult registration = registrationService.register(request);
        MvcResult login = mockMvc.perform(post("/login").with(csrf())
                        .param("email", "owner@example.com").param("password", "owner-password"))
                .andExpect(status().isFound())
                .andReturn();
        return new Owner(registration.organizationId(), registration.userId(),
                (MockHttpSession) login.getRequest().getSession(false));
    }

    private record Owner(UUID organizationId, UUID userId, MockHttpSession session) {
    }
}
