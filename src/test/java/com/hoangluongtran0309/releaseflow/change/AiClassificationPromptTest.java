package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.source.SourceType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AiClassificationPromptTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @ParameterizedTest
    @EnumSource(SourceType.class)
    void namesWhetherTheChangeIsMergedCodeOrATrackerIssue(SourceType type) {
        JsonNode user = userMessage(request(type, ""));

        assertThat(user.path("change").path("kind").stringValue())
                .isEqualTo(type == SourceType.LINEAR || type == SourceType.JIRA ? "tracker_issue" : "code_change");
        assertThat(user.has("pull_request")).isFalse();
    }

    @Test
    void sendsTheProjectsContextOnlyWhenThereIsOne() {
        assertThat(userMessage(request(SourceType.GITHUB, "")).path("project_context").isNull()).isTrue();
        assertThat(userMessage(request(null, "The CLI is a client.")).path("project_context").stringValue())
                .isEqualTo("The CLI is a client.");
        assertThat(userMessage(request(null, "")).path("change").path("kind").stringValue()).isEqualTo("code_change");
    }

    @Test
    void forbidsWhatTheEvidenceDoesNotSupportInEveryField() {
        assertThat(AiClassificationPrompt.system(request(SourceType.GITHUB, "")))
                .contains("Every field, narratives included, states only what the evidence supports")
                .contains("For a tracker_issue, never name files, code, or configuration it changed")
                .contains("describes that dependency")
                .contains("Never write about what the evidence lacks")
                .contains("in one sentence")
                .contains("only what the change's own text says it deliberately does not do yet")
                .doesNotContain("{dependency_rule}");
        assertThat(AiClassificationPrompt.TEMPERATURE).isZero();
    }

    // Read by every change, the dependency rule stopped dbvault-cli !5, which dropped the
    // unversioned API paths, from being marked breaking.
    @Test
    void carriesTheDependencyRuleOnlyForADependencyUpdate() {
        String ordinary = AiClassificationPrompt.system(request(SourceType.GITLAB, "", false));
        String dependencyUpdate = AiClassificationPrompt.system(request(SourceType.GITHUB, "", true));

        assertThat(ordinary)
                .doesNotContain(AiClassificationPrompt.DEPENDENCY_RULE)
                .doesNotContain("dependency update: it is breaking only when");
        assertThat(dependencyUpdate).contains(AiClassificationPrompt.DEPENDENCY_RULE);
        assertThat(userMessage(request(SourceType.GITLAB, "", false)).path("change").path("dependency_update").booleanValue())
                .isFalse();
        assertThat(userMessage(request(SourceType.GITHUB, "", true)).path("change").path("dependency_update").booleanValue())
                .isTrue();
    }

    @Test
    void putsTheRuleForAnUnsureBreakingChangeFirst() {
        for (boolean dependencyUpdate : new boolean[] {false, true}) {
            String system = AiClassificationPrompt.system(request(SourceType.GITHUB, "", dependencyUpdate));
            String rules = system.substring(system.indexOf("Rules:\n"));

            assertThat(rules).startsWith("Rules:\n- If you are unsure whether the change is breaking,"
                    + " set breaking_change and needs_human_review to true.\n");
        }
    }

    @Test
    void asksEachAudienceOfTheRequestForARelevanceItsEvidenceAHeadlineAndABody() {
        AiClassificationRequest request = request(SourceType.GITHUB, "");
        JsonNode narratives = AiClassificationPrompt.responseSchema(request, OBJECT_MAPPER)
                .path("properties").path("narratives");

        assertThat(narratives.path("required")).isEqualTo(OBJECT_MAPPER.valueToTree(request.audienceCodes()));
        for (String code : request.audienceCodes()) {
            assertThat(narratives.path("properties").path(code).path("required").toString())
                    .isEqualTo("[\"relevance\",\"evidence\",\"headline\",\"body\"]");
        }
        assertThat(AiClassificationPrompt.system(request))
                .contains("relevance (decide in this order: none when the audience's intent says that a change like this is none,"
                        + " or when this reader would neither notice nor need the change; full when the reader has to act, or"
                        + " needs detail that the headline cannot hold; brief in every other case)")
                .contains("one line of at most 20 words, without links or a final period)")
                .contains("return relevance none with an empty headline, body, and evidence");
    }

    // #111 and #245: a quotation nobody translated, and a thin change that no note leaves out.
    @Test
    void asksForAQuotationInItsOwnLanguageAndNeverForNothingWhenTheChangeIsThin() {
        assertThat(AiClassificationPrompt.system(request(SourceType.GITHUB, "")))
                .contains("evidence (the one passage, of at most " + NarrativeEvidence.WORDS + " words, that best supports the"
                        + " headline, copied character by character from the change, its linked issues, or project_context, in the"
                        + " language of its source; an empty string when relevance is none)")
                .contains("category values are identifiers; never translate them. A narrative's evidence is a quotation:"
                        + " copy it as it is written, and never translate it into output_language.")
                .contains("what_changed is never empty: when the change says nothing more than its title, restate the title")
                .contains("Leave the field empty instead; what_changed restates the title.")
                .contains("that alone does not make the change breaking: leave breaking_change false.")
                .contains("return relevance brief with a headline that restates the change, never none.");
    }

    // What the pilot of 2027-01-01 found: a note that says no step is given, and names written as plain words.
    @Test
    void asksForNoRemarkThatNothingIsToBeDoneAndForNamesInCode() {
        assertThat(AiClassificationPrompt.system(request(SourceType.GITHUB, "")))
                .contains("Never write that nothing needs to be done, that no step is given, or that somebody should review"
                        + " the change, unless the change's own text says so.")
                .endsWith("\n- A name that the evidence writes in code, between backticks, such as a file, path, command,"
                        + " option, setting, field, or value, is written in code in every neutral_core value, headline, and"
                        + " body too, exactly as it is there.\n");
    }

    // #245: what the parser needs to judge an answer without a summary is never sent.
    @Test
    void theContextCapAndAskingForNarrativesOnlyChangeNothingThatIsSent() {
        AiClassificationRequest request = request(SourceType.GITHUB, "");
        AiClassificationRequest other = new AiClassificationRequest(request.changeId(), request.title(), request.description(),
                request.labels(), request.targetBranch(), request.linkedIssues(), request.outputLanguage(),
                request.lockedCategory(), request.categories(), request.audiences(), request.contextThreshold(),
                request.trackerIssue(), request.projectContext(), request.dependencyUpdate(), 30, false).forNarrativesOnly();

        assertThat(other).isNotEqualTo(request);
        assertThat(AiClassificationPrompt.system(other)).isEqualTo(AiClassificationPrompt.system(request));
        assertThat(AiClassificationPrompt.userMessage(other, OBJECT_MAPPER))
                .isEqualTo(AiClassificationPrompt.userMessage(request, OBJECT_MAPPER));
        assertThat(AiClassificationPrompt.responseSchema(other, OBJECT_MAPPER))
                .isEqualTo(AiClassificationPrompt.responseSchema(request, OBJECT_MAPPER));
    }

    @Test
    void asksOnceWhetherTheChangeIsASecurityChange() {
        for (boolean dependencyUpdate : new boolean[] {false, true}) {
            AiClassificationRequest request = request(SourceType.GITHUB, "", dependencyUpdate);
            JsonNode schema = AiClassificationPrompt.responseSchema(request, OBJECT_MAPPER);

            assertThat(schema.path("required").toString()).isEqualTo("[\"category\",\"suggested_category\","
                    + "\"breaking_change\",\"security_change\",\"needs_human_review\",\"neutral_core\","
                    + "\"context_sufficiency\",\"narratives\"]");
            assertThat(schema.path("properties").path("security_change").toString()).isEqualTo("{\"type\":\"boolean\"}");
            String system = AiClassificationPrompt.system(request);
            assertThat(system).contains("- security_change: true only when the change alters how something that existed"
                    + " before it is protected, or remediates or introduces a vulnerability. Protection means"
                    + " authentication, authorization, secret or credential protection, cryptography, request forgery"
                    + " protection, and transport protection. Use only the change and project_context as evidence.\n");
            // Its meaning, and the rule both flags share.
            assertThat(system.split("security_change", -1)).hasSize(3);
        }
    }

    // ADR-0037, amended 2027-01-02: a feature that only limits or protects itself is neither.
    @Test
    void judgesBothFlagsByWhatExistedBeforeTheChange() {
        for (boolean dependencyUpdate : new boolean[] {false, true}) {
            assertThat(AiClassificationPrompt.system(request(SourceType.GITHUB, "", dependencyUpdate)))
                    .contains("- If you are unsure whether the change is breaking, set breaking_change and"
                            + " needs_human_review to true.\n"
                            + "- Judge breaking_change and security_change by what the change does to things that existed"
                            + " before it. A new feature's own limits, such as what it refuses or what cannot be changed"
                            + " later, do not make it breaking. The way it protects its own data, such as an encrypted"
                            + " password or a signed request, does not make it a security change. When a new feature also"
                            + " changes something older, such as a page that now needs a sign-in, that part decides.\n");
        }
    }

    private static AiClassificationRequest request(SourceType type, String context) {
        return request(type, context, false);
    }

    private static AiClassificationRequest request(SourceType type, String context, boolean dependencyUpdate) {
        AiClassificationRequest base = OpenAiCompatibleClassifierTest.request("Done.", null, "en");
        return new AiClassificationRequest(base.changeId(), base.title(), base.description(), base.labels(),
                base.targetBranch(), base.linkedIssues(), base.outputLanguage(), base.lockedCategory(), base.categories(),
                base.audiences(), base.contextThreshold(), type != null && type.isIssueTracker(), context, dependencyUpdate,
                base.contextCap(), base.narrativesOnly());
    }

    private static JsonNode userMessage(AiClassificationRequest request) {
        return OBJECT_MAPPER.readTree(AiClassificationPrompt.userMessage(request, OBJECT_MAPPER));
    }
}
