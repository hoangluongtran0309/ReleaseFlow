package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.category.CategoryRef;
import com.hoangluongtran0309.releaseflow.category.CategorySuggestionDraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One validated AI answer. The rules and review triggers decide what is kept. An answer
 * {@link #withoutSummary} has only a context score and reasons.
 *
 * @param category a category of the catalog the AI was given
 * @param security whether the AI found that the change changes a security property, or
 *     remediates or introduces a vulnerability (ADR-0037)
 * @param summary what changed and why, or null when the AI had too little to summarize it
 * @param narratives the change explained for each audience, keyed by audience code;
 *     an audience the AI wrote nothing usable for is absent
 * @param suggestion a new category the AI proposed because none fit, or null; only
 *     present when {@code category} is Unknown
 * @param contextScore how much evidence the pull request gave, from 0 to 100
 * @param contextReasons short codes for missing evidence
 * @param correctedMigrationKind the kind the AI returned when it did not match the
 *     migration step and was corrected, empty when it was not a string; null when it
 *     matched
 */
record AiClassification(
        CategoryRef category,
        boolean breaking,
        boolean security,
        boolean needsHumanReview,
        NeutralSummary summary,
        Map<String, AudienceNarrative> narratives,
        CategorySuggestionDraft suggestion,
        int contextScore,
        List<String> contextReasons,
        String correctedMigrationKind
) {

    AiClassification {
        Objects.requireNonNull(category, "category must not be null");
        narratives = Map.copyOf(narratives);
        contextReasons = List.copyOf(contextReasons);
        if (contextScore < 0 || contextScore > 100) {
            throw new IllegalArgumentException("A context score is between 0 and 100.");
        }
        if (suggestion != null && !category.isUnknown()) {
            throw new IllegalArgumentException("Only an Unknown answer carries a category suggestion.");
        }
        if (summary == null && (!category.isUnknown() || breaking || security || needsHumanReview || !narratives.isEmpty()
                || suggestion != null || correctedMigrationKind != null)) {
            throw new IllegalArgumentException("An answer without a summary decides nothing.");
        }
    }

    /** The audiences whose narrative names no passage that is in what the AI was sent, in code order. */
    List<String> narrativesWithoutEvidence() {
        return narratives.entrySet().stream()
                .filter(narrative -> narrative.getValue().lacksEvidence())
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    /** The same answer without its narratives, for a change whose words a person wrote. */
    AiClassification withoutNarratives() {
        return new AiClassification(category, breaking, security, needsHumanReview, summary, Map.of(), suggestion,
                contextScore, contextReasons, correctedMigrationKind);
    }

    /**
     * The AI had too little to say what changed. Nothing else it answered decides anything: no
     * category, flag, narrative, or proposal is taken from it, only its score and reasons
     * (ADR-0013, amended 2026-12-25).
     */
    static AiClassification withoutSummary(int contextScore, List<String> contextReasons) {
        List<String> reasons = new ArrayList<>(contextReasons);
        reasons.add(ContextSufficiency.NO_AI_SUMMARY);
        return new AiClassification(CategoryRef.UNKNOWN, false, false, false, null, Map.of(), null, contextScore, reasons, null);
    }
}
