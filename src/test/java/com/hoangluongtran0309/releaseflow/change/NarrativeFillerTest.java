package com.hoangluongtran0309.releaseflow.change;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #113, ADR-0035 amended 2026-12-23: a narrative's closing sentence that only says nothing needs
 * doing is left out and kept beside it; anything that tells the reader something stays. The
 * sentences are gpt-4.1's, from the recorded and captured answers the rule was measured on.
 */
class NarrativeFillerTest {

    private static final String BEFORE = "Backups retry once when the upload fails.";

    @ParameterizedTest
    @ValueSource(strings = {
            "No operational changes are required.",
            "No migration steps are required.",
            "No action is required from users.",
            "No operational changes or migration steps are required.",
            "No action is required for existing installations.",
            "No changes to deployment or configuration are required.",
            "No migration steps are required for existing code.",
            "No operational changes or rollbacks are required.",
            "No action is needed.",
            "No changes are needed in your code.",
            "No configuration or operational changes are required.",
            "No migration is needed.",
            "No action is needed on their part.",
            "No migration steps are required for this update.",
            "No changes required in client code.",
            "There are no operational changes or actions required.",
            "You don't need to do anything for this change.",
            "No action is required unless customers want to use this feature.",
            "No changes are needed unless you want to use or test the new parameter.",
            "No action is required unless you want to use this feature in your scripts.",
            "Không cần thao tác gì thêm.",
            "Không yêu cầu thay đổi nào.",
    })
    void aClosingVerdictThatNothingNeedsDoingIsLeftOut(String sentence) {
        NarrativeFiller.Filtered filtered = NarrativeFiller.filter(BEFORE + " " + sentence);
        assertThat(filtered.body()).isEqualTo(BEFORE);
        assertThat(filtered.leftOut()).isEqualTo(sentence);
    }

    @Test
    void aListMarkerAndAnExclamationMarkAreRead() {
        assertThat(NarrativeFiller.filter("- Backups retry once.\n- No action is required!"))
                .isEqualTo(new NarrativeFiller.Filtered("- Backups retry once.", "No action is required!"));
        assertThat(NarrativeFiller.filter("Backups retry once.\n\n1. No action is needed."))
                .isEqualTo(new NarrativeFiller.Filtered("Backups retry once.", "No action is needed."));
    }

    // Anything more than the verdict tells the reader something, so it stays.
    @ParameterizedTest
    @ValueSource(strings = {
            "No action is needed: existing configurations keep working.",
            "No action is needed; existing configurations keep working.",
            "No action is needed, because existing configurations keep working.",
            "No action is needed, existing configurations keep working.",
            "No migration steps are required, but note that a target's engine cannot be changed after registration.",
            "No code changes are required for contributors unless they rely on the previous naming scheme.",
            "No changes are required in existing code if you already use these providers.",
            "No action is needed unless troubleshooting related API queries.",
            "No action is required unless customers ask how to use this information.",
    })
    void aVerdictWithAnythingMoreIsKept(String sentence) {
        assertKept(sentence);
    }

    // Approved 2026-12-23: when, or by whose hand, nothing is needed is information.
    @ParameterizedTest
    @ValueSource(strings = {
            "No manual migration is needed.",
            "No immediate action is required from contributors.",
            "No operational changes or manual steps are required.",
            "No immediate code changes required.",
            "No immediate migration is needed.",
            "No immediate migration is required.",
            "No immediate migration or operational steps are required.",
            "No immediate rollback or intervention is needed.",
            "No manual migration steps are required.",
            "No manual steps are needed for this update.",
            "No migration or immediate operational action is needed.",
            "No rollback or manual intervention is required.",
            "No rollback or manual intervention needed.",
            "No rollback or manual migration is needed.",
            "No changes are required manually.",
            "No action is required immediately.",
            "No operational changes are required at this stage.",
            "Không cần thao tác thủ công nào.",
            "Không cần thay đổi gì ngay lúc này.",
            "Không cần thao tác gì thêm ở giai đoạn này.",
            "Không cần hành động nào ngay lập tức.",
    })
    void aVerdictThatSaysManualImmediateOrAtThisStageIsKept(String sentence) {
        assertKept(sentence);
    }

    // Telling readers a change does not affect them is a narrative's job (ADR-0035).
    @ParameterizedTest
    @ValueSource(strings = {
            "No product behavior has changed.",
            "No code or behavior changes were made.",
            "No user-facing changes or required actions.",
    })
    void whatChangedIsNotFiller(String sentence) {
        assertKept(sentence);
    }

    @Test
    void onlyTheLastSentenceAndNeverTheOnlyOne() {
        assertBodyKept("No action is required. " + BEFORE);
        String only = "No operational changes are required.";
        assertThat(NarrativeFiller.filter(only)).isEqualTo(new NarrativeFiller.Filtered(only, null));
        assertThat(NarrativeFiller.filter("")).isEqualTo(new NarrativeFiller.Filtered("", null));
    }

    @Test
    void aBreakingChangeOrOneWithAMigrationStepKeepsEveryNarrativeAsItIs() {
        Map<String, AudienceNarrative> narratives = Map.of("operator",
                new AudienceNarrative(Relevance.FULL, "Backups retry.", BEFORE + " No operational changes are required."));
        assertThat(NarrativeFiller.apply(narratives, true)).isEqualTo(narratives);

        AudienceNarrative filtered = NarrativeFiller.apply(narratives, false).get("operator");
        assertThat(filtered).isEqualTo(new AudienceNarrative(Relevance.FULL, "Backups retry.", BEFORE,
                "No operational changes are required.", null));
    }

    @Test
    void theHeadlineAndAKeptNarrativeAreUntouched() {
        Map<String, AudienceNarrative> narratives = new LinkedHashMap<>();
        narratives.put("support", new AudienceNarrative(Relevance.BRIEF, "No action is required.", BEFORE));
        narratives.put("dba", new AudienceNarrative(Relevance.FULL, "", BEFORE + " No product behavior has changed."));
        assertThat(NarrativeFiller.apply(narratives, false)).isEqualTo(narratives);
    }

    // #113's examples: dbvault's v1.4.0 narratives as gpt-4.1 wrote them (PR 73, PR 74, MR 15, PR 75).
    @Test
    void theV140NarrativesLoseOnlyTheirFiller() {
        assertLeftOut("The Backups list logic was updated so that jobs starting and finishing within the same second"
                        + " show `under 1 s` instead of `0 s`. This avoids confusion about whether the backup actually ran.",
                "No changes are needed in your code.");
        assertLeftOut("The GET /api/v1/targets/{id}/backups endpoint accepts limit=N to return only the newest N backups,"
                        + " applied after any status filter. Invalid limits (<1) return a 400 error.",
                "No changes are needed unless you want to use or test the new parameter.");
        assertLeftOut("You can now use the limit parameter to fetch only the latest N backups for a target, reducing data"
                        + " transfer for large histories.",
                "No action is required unless you want to use this feature in your scripts.");
        assertLeftOut("Operators can now preview, via CLI, which backups a retention policy would delete. This aids in"
                        + " validating retention settings before applying changes.",
                "No configuration or operational changes are required.");
        assertBodyKept("The API guide now includes a detailed example for the retention preview feature, helping users"
                + " understand how to use it. No product behavior has changed.");
        assertBodyKept("Customers can now request only the latest N backups for a target using the limit parameter."
                + " No action is needed unless troubleshooting related API queries.");
    }

    @Test
    void aBlankLeftOutIsNone() {
        assertThat(new AudienceNarrative(Relevance.FULL, "", BEFORE, " ", null).leftOut()).isNull();
        assertThat(new AudienceNarrative(Relevance.FULL, "", BEFORE).leftOut()).isNull();
    }

    private static void assertKept(String sentence) {
        assertBodyKept(BEFORE + " " + sentence);
    }

    private static void assertLeftOut(String kept, String sentence) {
        assertThat(NarrativeFiller.filter(kept + " " + sentence)).isEqualTo(new NarrativeFiller.Filtered(kept, sentence));
    }

    private static void assertBodyKept(String body) {
        assertThat(NarrativeFiller.filter(body)).isEqualTo(new NarrativeFiller.Filtered(body, null));
    }
}
