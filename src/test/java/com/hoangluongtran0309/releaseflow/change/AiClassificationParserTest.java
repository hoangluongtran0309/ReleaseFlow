package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.category.CategoryGroup;
import com.hoangluongtran0309.releaseflow.category.CategorySuggestionDraft;
import com.hoangluongtran0309.releaseflow.support.TestCategories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiClassificationParserTest {

    // A complete answer; %s is where its security answer goes, so a test can leave it out.
    private static final String VALID = """
            {"category":"fix","breaking_change":false%s,"needs_human_review":false,
             "context_sufficiency":{"score":90,"reasons":[]},
             "neutral_core":{"what_changed":"Derives a key per target.","why_changed":"","technical_detail":"",
             "migration_step":"","migration_kind":"none","limitations":""}}
            """;

    private static final AiClassificationRequest REQUEST = OpenAiCompatibleClassifierTest.request(null, null, "en");
    private static final String SUMMARY = "\"context_sufficiency\":{\"score\":90,\"reasons\":[]},\"neutral_core\":{\"what_changed\":\"Adds audit logs.\",\"why_changed\":\"\","
            + "\"technical_detail\":\"\",\"migration_step\":\"\"}";

    private final AiClassificationParser parser = new AiClassificationParser(new ObjectMapper());

    @Test
    void parsesAValidAnswerAndIgnoresExtraFields() {
        AiClassification answer = parser.parse("""
                {"category":"fix","breaking_change":true,"security_change":false,"needs_human_review":false,"confidence":0.4,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"  Trims input.  ","why_changed":"","technical_detail":"Strip()",
                 "migration_step":"","narratives":{"end_user":"ignored"}}}
                """, REQUEST);

        assertThat(answer).isEqualTo(new AiClassification(
                TestCategories.FIX,
                true,
                false,
                false,
                new NeutralSummary("Trims input.", "", "Strip()", ""),
                Map.of(),
                null,
                90,
                List.of(),
                null
        ));
    }

    @Test
    void keepsAProposedCategoryWithAnUnknownAnswer() {
        AiClassification answer = parser.parse("""
                {"category":"UNKNOWN","breaking_change":false,"security_change":false,"needs_human_review":true,%s,
                 "suggested_category":{"code":" audit-log ","display_name":"Audit log","group":"feature",
                 "rationale":"No listed category covers auditing."}}
                """.formatted(SUMMARY), REQUEST);

        assertThat(answer.category()).isEqualTo(TestCategories.UNKNOWN);
        assertThat(answer.suggestion()).isEqualTo(new CategorySuggestionDraft(
                "AUDIT_LOG", "Audit log", CategoryGroup.FEATURE, "No listed category covers auditing."));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"category\":\"feature\",\"suggested_category\":{\"code\":\"AUDIT\",\"display_name\":\"Audit\",\"group\":\"feature\",\"rationale\":\"\"}",
            "\"category\":\"unknown\",\"suggested_category\":{\"code\":\"\",\"display_name\":\"\",\"group\":\"other\",\"rationale\":\"\"}",
            "\"category\":\"unknown\",\"suggested_category\":{\"code\":\"9lives\",\"display_name\":\"Cats\",\"group\":\"other\",\"rationale\":\"\"}",
            "\"category\":\"unknown\",\"suggested_category\":{\"code\":\"fix\",\"display_name\":\"Fix\",\"group\":\"fix\",\"rationale\":\"\"}",
            "\"category\":\"unknown\",\"suggested_category\":null",
            "\"category\":\"unknown\""
    })
    void dropsProposalsThatAreEmptyInvalidAlreadyListedOrNotForAnUnknownAnswer(String fields) {
        AiClassification answer = parser.parse(
                "{" + fields + ",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":true," + SUMMARY + "}", REQUEST);

        assertThat(answer.suggestion()).isNull();
    }

    @Test
    void defaultsAProposalsNameAndGroup() {
        AiClassification answer = parser.parse("""
                {"category":"unknown","breaking_change":false,"security_change":false,"needs_human_review":true,%s,
                 "suggested_category":{"code":"COMPLIANCE","display_name":"  ","group":"legal","rationale":"%s"}}
                """.formatted(SUMMARY, "r".repeat(1500)), REQUEST);

        assertThat(answer.suggestion().displayName()).isEqualTo("COMPLIANCE");
        assertThat(answer.suggestion().group()).isEqualTo(CategoryGroup.OTHER);
        assertThat(answer.suggestion().rationale()).hasSize(CategorySuggestionDraft.RATIONALE_LIMIT).endsWith("…");
    }

    @Test
    void keepsTheNarrativesOfRequestedAudiencesOnly() {
        AiClassification answer = parser.parse("""
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"Trims input.","why_changed":"","technical_detail":"","migration_step":""},
                 "narratives":{"operator":"  Watch the import logs.  ","end_user":"   ","contributor":"Not requested."}}
                """, REQUEST);

        // A plain string, as answers were before ADR-0035, is a full body.
        assertThat(answer.narratives()).containsExactly(Map.entry("operator", AudienceNarrative.of("Watch the import logs.").withEvidence("")));
    }

    @Test
    void readsARelevanceAHeadlineAndABodyForEachAudience() {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"brief","headline":"  Exports queue in the background.  ","body":" Watch the queue. ",
                             "evidence":" tidy exporter "},
                 "end_user":{"relevance":"none","headline":"","body":""}}"""), REQUEST);

        assertThat(answer.narratives()).containsOnly(
                Map.entry("operator", new AudienceNarrative(Relevance.BRIEF, "Exports queue in the background.", "Watch the queue.")
                        .withEvidence("tidy exporter")),
                // None says something having no narrative would not: the note leaves the change out.
                Map.entry("end_user", new AudienceNarrative(Relevance.NONE, "", ""))
        );
    }

    // One audience's slip must not cost the whole answer (ADR-0035).
    @ParameterizedTest
    @ValueSource(strings = {"\"often\"", "\"\"", "null", "3"})
    void readsAnUnknownOrMissingRelevanceAsFull(String relevance) {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":%s,"headline":"Exports queue.","body":"Watch the queue."}}""".formatted(relevance)), REQUEST);

        assertThat(answer.narratives().get("operator"))
                .isEqualTo(new AudienceNarrative(Relevance.FULL, "Exports queue.", "Watch the queue.").withEvidence(""));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty twentyone",
            "Exports queue.\\nWatch the queue.",
            "Specific queue limits are not detailed.",
            "The rollback steps are not provided.",
            "No mention of multi-user support or role-based access."
    })
    void dropsAHeadlineThatIsTooLongOnSeveralLinesOrARemarkOnTheInput(String headline) {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"full","headline":"%s","body":"Watch the queue."}}""".formatted(headline)), REQUEST);

        assertThat(answer.narratives().get("operator")).isEqualTo(new AudienceNarrative(Relevance.FULL, "", "Watch the queue.").withEvidence(""));
    }

    @Test
    void keepsAHeadlineOfTwentyWords() {
        String headline = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen "
                + "sixteen seventeen eighteen nineteen twenty";
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"full","headline":"%s","body":""}}""".formatted(headline)), REQUEST);

        assertThat(answer.narratives().get("operator").headline()).isEqualTo(headline);
    }

    @Test
    void dropsTheSentencesOfABodyThatRemarkOnTheInput() {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"full","headline":"","body":"Watch the export queue. Rollback steps are not provided. The change does not mention retries."},
                 "end_user":{"relevance":"full","headline":"","body":"The exact limits are not specified. No mention of multi-user support."}}"""), REQUEST);

        assertThat(answer.narratives().get("operator").body()).isEqualTo("Watch the export queue.");
        // Left with nothing, and full, it says no more than having no narrative.
        assertThat(answer.narratives()).doesNotContainKey("end_user");
    }

    // #113: beside a fact only the remark goes, and a headline with one goes as any other remark does.
    @Test
    void leavesOutARemarkThatNoStepIsGiven() {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"full","headline":"No migration step is specified.","body":"Deleting old artifacts is logged, and no migration step is specified."},
                 "end_user":{"relevance":"brief","headline":"Exports queue","body":"No customer action is described."}}"""), REQUEST);

        assertThat(answer.narratives().get("operator"))
                .isEqualTo(new AudienceNarrative(Relevance.FULL, "", "Deleting old artifacts is logged.").withEvidence(""));
        assertThat(answer.narratives().get("end_user"))
                .isEqualTo(new AudienceNarrative(Relevance.BRIEF, "Exports queue", "").withEvidence(""));
    }

    @Test
    void aStepThatOnlySaysNoneIsGivenIsNoStep() {
        AiClassification answer = parser.parse(core("\"No migration step is specified.\"", "\"none\"", "\"\""), REQUEST);

        assertThat(answer.summary().migrationStep()).isEmpty();
        assertThat(answer.summary().migrationKind()).isEqualTo(MigrationKind.NONE);
    }

    @Test
    void leavesOutANarrativeThatSaysNothing() {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"full","headline":" ","body":""},
                 "end_user":{"relevance":"brief","headline":"","body":""}}"""), REQUEST);

        assertThat(answer.narratives()).containsOnly(Map.entry("end_user", new AudienceNarrative(Relevance.BRIEF, "", "")));
    }

    // #111, ADR-0035 amended 2026-12-31: a passage counts only when it is there, and only words
    // said to a reader need one.
    @ParameterizedTest
    @ValueSource(strings = {"", ",\"evidence\":\"\"", ",\"evidence\":null", ",\"evidence\":3", ",\"evidence\":\"Recent backups load faster.\""})
    void aNarrativeWhosePassageIsNotThereHasAnEmptyOne(String evidence) {
        AiClassification answer = parser.parse(withNarratives("""
                {"operator":{"relevance":"brief","headline":"Exports queue.","body":""%s},
                 "end_user":{"relevance":"none","headline":"Nothing to see.","body":""%s}}""".formatted(evidence, evidence)), REQUEST);

        assertThat(answer.narratives().get("operator").lacksEvidence()).isTrue();
        assertThat(answer.narratives().get("end_user").evidence()).isNull();
        assertThat(answer.narrativesWithoutEvidence()).containsExactly("operator");
    }

    private static String withNarratives(String narratives) {
        return """
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"Trims input.","why_changed":"","technical_detail":"","migration_step":""},
                 "narratives":%s}
                """.formatted(narratives);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"narratives\":null", ",\"narratives\":[]", ",\"narratives\":{\"operator\":42}"})
    void acceptsMissingOrMistypedNarrativesWithoutThem(String narratives) {
        AiClassification answer = parser.parse("""
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"Trims input.","why_changed":"","technical_detail":"","migration_step":""}%s}
                """.formatted(narratives), REQUEST);

        assertThat(answer.narratives()).isEmpty();
        assertThat(answer.summary().whatChanged()).isEqualTo("Trims input.");
    }

    @ParameterizedTest
    @CsvSource({"150, 100", "-3, 0", "59.6, 60"})
    void clampsAndRoundsTheContextScore(String score, int expected) {
        AiClassification answer = parser.parse("""
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":%s,"reasons":[" NO_PROBLEM_STATEMENT ","",42,"A","B","C","D","E"]},
                 "neutral_core":{"what_changed":"Trims input.","why_changed":"","technical_detail":"","migration_step":""}}
                """.formatted(score), REQUEST);

        assertThat(answer.contextScore()).isEqualTo(expected);
        assertThat(answer.contextReasons()).containsExactly("NO_PROBLEM_STATEMENT", "A", "B", "C", "D");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"context_sufficiency\":null", ",\"context_sufficiency\":{\"reasons\":[]}",
            ",\"context_sufficiency\":{\"score\":\"high\",\"reasons\":[]}"})
    void rejectsAnAnswerWithoutAContextScore(String context) {
        assertThatThrownBy(() -> parser.parse("""
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false%s,
                 "neutral_core":{"what_changed":"Trims input.","why_changed":"","technical_detail":"","migration_step":""}}
                """.formatted(context), REQUEST))
                .isInstanceOf(AiClassificationException.class);
    }

    @Test
    void keepsAMigrationKindThatMatchesItsStepAndTheLimitations() {
        AiClassification answer = parser.parse(core("\"Rename EXPORT_DIR to EXPORT_PATH.\"", "\"required\"",
                "\"Validation is enforced only for MongoDB.\""), REQUEST);

        assertThat(answer.summary().migrationKind()).isEqualTo(MigrationKind.REQUIRED);
        assertThat(answer.summary().limitations()).isEqualTo("Validation is enforced only for MongoDB.");
        assertThat(answer.correctedMigrationKind()).isNull();
    }

    // One slip must not cost the category, the summary, and every narrative (ADR-0035).
    @ParameterizedTest
    @CsvSource(delimiterString = "|", value = {
            "'\"Rename EXPORT_DIR to EXPORT_PATH.\"' | '\"none\"'        | RECOMMENDED | none",
            "'\"Rename EXPORT_DIR to EXPORT_PATH.\"' | '\"unspecified\"' | RECOMMENDED | unspecified",
            "'\"Rename EXPORT_DIR to EXPORT_PATH.\"' | '\"optional\"'    | RECOMMENDED | optional",
            "'\"Rename EXPORT_DIR to EXPORT_PATH.\"' | null              | UNSPECIFIED | ''",
            "'\"\"'                      | '\"required\"'    | NONE        | required",
            "'\"\"'                      | '\"conditional\"' | NONE        | conditional"
    })
    void correctsAMigrationKindThatDoesNotMatchItsStep(String step, String kind, MigrationKind expected, String returned) {
        AiClassification answer = parser.parse(core(step, kind, "\"\""), REQUEST);

        assertThat(answer.summary().migrationKind()).isEqualTo(expected);
        assertThat(answer.correctedMigrationKind()).isEqualTo(returned);
    }

    // Nothing says how much the step asks, so it is never presented as required, and a
    // person checks it.
    @Test
    void aStepWithoutAKindIsUnspecifiedAndCorrected() {
        AiClassification answer = parser.parse("""
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"Keys per target.",
                 "why_changed":"","technical_detail":"","migration_step":"Rename EXPORT_DIR to EXPORT_PATH."}}
                """, REQUEST);

        assertThat(answer.summary().migrationKind()).isEqualTo(MigrationKind.UNSPECIFIED);
        assertThat(answer.correctedMigrationKind()).isEmpty();
        assertThat(ReviewTrigger.migrationKindMismatch(answer.correctedMigrationKind()))
                .isEqualTo(new ReviewTrigger(ReviewTriggerType.MIGRATION_KIND_MISMATCH, null));
    }

    @Test
    void dropsTheLimitationsThatAreAboutTheInput() {
        AiClassification answer = parser.parse(core("\"\"", "\"none\"",
                "\"Validation is enforced only for MongoDB. Rollback steps are not provided.\""), REQUEST);
        AiClassification remarksOnly = parser.parse(core("\"\"", "\"none\"",
                "\"Technical specifics are not detailed.\""), REQUEST);

        assertThat(answer.summary().limitations()).isEqualTo("Validation is enforced only for MongoDB.");
        assertThat(remarksOnly.summary().limitations()).isEmpty();
    }

    // A step that only says nothing needs doing is no step, so none stays none and its fact
    // stays in the limitations the AI wrote.
    @Test
    void dropsAStepThatOnlySaysNothingNeedsDoing() {
        AiClassification answer = parser.parse(core(
                "\"No immediate action is required; existing passwords are migrated to per-target keys when edited.\"",
                "\"none\"",
                "\"Existing passwords keep the master key until each target is next saved.\""), REQUEST);

        assertThat(answer.summary().migrationStep()).isEmpty();
        assertThat(answer.summary().migrationKind()).isEqualTo(MigrationKind.NONE);
        assertThat(answer.summary().limitations()).isEqualTo("Existing passwords keep the master key until each target is next saved.");
        assertThat(answer.correctedMigrationKind()).isNull();
    }

    @Test
    void aKindForAStepThatSaysNothingNeedsDoingIsCorrectedToNone() {
        AiClassification answer = parser.parse(core("\"No migration required.\"", "\"recommended\"", "\"\""), REQUEST);

        assertThat(answer.summary().migrationStep()).isEmpty();
        assertThat(answer.summary().migrationKind()).isEqualTo(MigrationKind.NONE);
        assertThat(answer.correctedMigrationKind()).isEqualTo("recommended");
    }

    @Test
    void dropsTheLimitationsThatOnlyStateTheScope() {
        AiClassification answer = parser.parse(core("\"\"", "\"none\"",
                "\"Certificate validation is enforced only for MongoDB. The change has no impact on PostgreSQL targets.\""), REQUEST);
        AiClassification scopeOnly = parser.parse(core("\"\"", "\"none\"",
                "\"It only affects the CI environment.\""), REQUEST);

        assertThat(answer.summary().limitations()).isEqualTo("Certificate validation is enforced only for MongoDB.");
        assertThat(scopeOnly.summary().limitations()).isEmpty();
    }

    @Test
    void anAnswerWithoutAKindOrLimitationsForAnEmptyStepNeedsNoCorrection() {
        AiClassification answer = parser.parse("""
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,%s}
                """.formatted(SUMMARY), REQUEST);

        assertThat(answer.summary().migrationKind()).isEqualTo(MigrationKind.NONE);
        assertThat(answer.summary().limitations()).isEmpty();
        assertThat(answer.correctedMigrationKind()).isNull();
    }

    private static String core(String step, String kind, String limitations) {
        return """
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"Keys per target.",
                 "why_changed":"","technical_detail":"","migration_step":%s,"migration_kind":%s,"limitations":%s}}
                """.formatted(step, kind, limitations);
    }

    // ADR-0013, amended 2026-12-25: what the AI said besides its score and reasons decides nothing.
    @ParameterizedTest
    @CsvSource({"20, 100", "90, 30", "59, 100"})
    void anAnswerWithoutASummaryKeepsOnlyItsInsufficientContext(int score, int cap) {
        AiClassification answer = parser.parse(withoutSummary(score), request(cap, false));

        assertThat(answer).isEqualTo(new AiClassification(TestCategories.UNKNOWN, false, false, false, null, Map.of(), null,
                score, List.of("NO_PROBLEM_STATEMENT", "NO_AI_SUMMARY"), null));
    }

    @ParameterizedTest
    @CsvSource({"60, 100", "90, 60", "90, 100"})
    void anAnswerWithoutASummaryIsRefusedWhenTheContextIsSufficient(int score, int cap) {
        assertThatThrownBy(() -> parser.parse(withoutSummary(score), request(cap, false)))
                .isInstanceOf(AiClassificationException.class)
                .hasMessage(AiClassificationParser.INVALID);
    }

    @Test
    void anAnswerWithoutASummaryToARequestForNarrativesIsRefused() {
        assertThatThrownBy(() -> parser.parse(withoutSummary(20), request(30, true)))
                .isInstanceOf(AiClassificationException.class)
                .hasMessage(AiClassificationParser.INVALID);
    }

    // Only an empty what_changed is accepted: an answer malformed anywhere else is still refused whole.
    @ParameterizedTest
    @ValueSource(strings = {"\"what_changed\":\"  \",", "\"category\":\"UNKNOWN\"", "\"breaking_change\":true", "\"why_changed\":\"\","})
    void aMalformedAnswerWithoutASummaryIsStillRefused(String field) {
        String broken = field.startsWith("\"category") ? "\"category\":\"NOT_LISTED\""
                : field.startsWith("\"breaking") ? "\"breaking_change\":\"yes\"" : "";
        assertThat(withoutSummary(20)).contains(field);

        assertThatThrownBy(() -> parser.parse(withoutSummary(20).replace(field, broken), request(30, false)))
                .isInstanceOf(AiClassificationException.class);
    }

    // The mark keeps a change from ever being asked about again, so the AI cannot set it.
    @Test
    void theAiNeverSetsTheReasonThatItGaveNoSummary() {
        AiClassification answer = parser.parse(VALID.formatted(",\"security_change\":false")
                .replace("\"reasons\":[]", "\"reasons\":[\" NO_AI_SUMMARY \",\"NO_TICKET\"]"), REQUEST);

        assertThat(answer.contextReasons()).containsExactly("NO_TICKET");
    }

    // The answer #245 records, and more: flags, a proposed category, and a step that must all be ignored.
    private static String withoutSummary(int score) {
        return """
                {"category":"UNKNOWN","breaking_change":true,"security_change":true,"needs_human_review":true,
                 "suggested_category":{"code":"HOTFIX","display_name":"Hotfix","group":"fix","rationale":"It says fix."},
                 "context_sufficiency":{"score":%d,"reasons":["NO_PROBLEM_STATEMENT"]},
                 "neutral_core":{"what_changed":"  ","why_changed":"","technical_detail":"Unknown.",
                 "migration_step":"Check your setup.","migration_kind":"none","limitations":""},
                 "narratives":{"operator":{"relevance":"none","headline":"","body":""},
                 "end_user":{"relevance":"full","headline":"A fix","body":"Something was fixed."}}}
                """.formatted(score);
    }

    private static AiClassificationRequest request(int contextCap, boolean narrativesOnly) {
        return new AiClassificationRequest(REQUEST.changeId(), REQUEST.title(), REQUEST.description(), REQUEST.labels(),
                REQUEST.targetBranch(), REQUEST.linkedIssues(), REQUEST.outputLanguage(), REQUEST.lockedCategory(),
                REQUEST.categories(), REQUEST.audiences(), REQUEST.contextThreshold(), REQUEST.trackerIssue(),
                REQUEST.projectContext(), REQUEST.dependencyUpdate(), contextCap, narrativesOnly);
    }

    @Test
    void shortensOverlongSummaryFields() {
        String answer = """
                {"category":"fix","breaking_change":false,"security_change":false,"needs_human_review":false,
                 "context_sufficiency":{"score":90,"reasons":[]},"neutral_core":{"what_changed":"%s","why_changed":"","technical_detail":"","migration_step":""}}
                """.formatted("w".repeat(3000));

        assertThat(parser.parse(answer, REQUEST).summary().whatChanged())
                .hasSize(AiClassificationParser.SUMMARY_FIELD_LIMIT)
                .endsWith("…");
    }

    @Test
    void readsTheSecurityAnswer() {
        AiClassification answer = parser.parse(VALID.formatted(",\"security_change\":true"), REQUEST);

        assertThat(answer.security()).isTrue();
        assertThat(answer.breaking()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"security_change\":\"yes\"", ",\"security_change\":null", ",\"security_change\":1"})
    void rejectsAnAnswerWithoutABooleanSecurityAnswer(String security) {
        assertThatThrownBy(() -> parser.parse(VALID.formatted(security), REQUEST))
                .isInstanceOf(AiClassificationException.class)
                .hasMessage(AiClassificationParser.INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "not json",
            "[]",
            "{\"category\":\"security\",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":false,\"neutral_core\":{\"what_changed\":\"x\",\"why_changed\":\"\",\"technical_detail\":\"\",\"migration_step\":\"\"}}",
            "{\"category\":\"performance-ish\",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":false,\"neutral_core\":{\"what_changed\":\"x\",\"why_changed\":\"\",\"technical_detail\":\"\",\"migration_step\":\"\"}}",
            "{\"category\":\"fix\",\"breaking_change\":\"no\",\"needs_human_review\":false,\"neutral_core\":{\"what_changed\":\"x\",\"why_changed\":\"\",\"technical_detail\":\"\",\"migration_step\":\"\"}}",
            "{\"category\":\"fix\",\"breaking_change\":false,\"security_change\":false,\"neutral_core\":{\"what_changed\":\"x\",\"why_changed\":\"\",\"technical_detail\":\"\",\"migration_step\":\"\"}}",
            "{\"category\":\"fix\",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":false}",
            "{\"category\":\"fix\",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":false,\"neutral_core\":{\"what_changed\":\"x\",\"why_changed\":\"\",\"technical_detail\":\"\"}}",
            "{\"category\":\"fix\",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":false,\"neutral_core\":{\"what_changed\":\"  \",\"why_changed\":\"\",\"technical_detail\":\"\",\"migration_step\":\"\"}}",
            "{\"category\":\"fix\",\"breaking_change\":false,\"security_change\":false,\"needs_human_review\":false,\"neutral_core\":{\"what_changed\":\"x\",\"why_changed\":null,\"technical_detail\":\"\",\"migration_step\":\"\"}}"
    })
    void rejectsIncompleteOrMistypedAnswers(String content) {
        assertThatThrownBy(() -> parser.parse(content, REQUEST))
                .isInstanceOf(AiClassificationException.class)
                .hasMessage(AiClassificationParser.INVALID);
    }
}
