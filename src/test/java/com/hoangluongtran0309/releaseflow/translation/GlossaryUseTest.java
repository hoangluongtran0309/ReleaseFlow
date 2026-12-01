package com.hoangluongtran0309.releaseflow.translation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** How a language's translations add up their glossary use and its counts (ADR-0036, amended 2026-11-30). */
class GlossaryUseTest {

    @Test
    void finding42AddsUpToSixteenOfSeventeenTextsAndStaysNotApplied() {
        GlossaryUse combined = GlossaryUse.combine(List.of(
                GlossaryUse.fromOutcome("applied", 11, 0),
                GlossaryUse.fromOutcome("applied", 1, 0),
                GlossaryUse.fromOutcome("glossary_answer_untranslated", 5, 1)));

        assertThat(combined.status()).isEqualTo(GlossaryUse.Status.NOT_APPLIED);
        assertThat(combined.reason()).isEqualTo("glossary_answer_untranslated");
        assertThat(combined.texts()).isEqualTo(17);
        assertThat(combined.textsWithout()).isEqualTo(1);
        assertThat(combined.textsWith()).isEqualTo(16);
        assertThat(combined.countedFallback()).isTrue();
    }

    @Test
    void everyTextAppliedCountsThemAllWithNoneWithout() {
        GlossaryUse combined = GlossaryUse.combine(List.of(
                GlossaryUse.fromOutcome("applied", 4, 0), GlossaryUse.fromOutcome("applied", 1, 0)));

        assertThat(combined).isEqualTo(new GlossaryUse(GlossaryUse.Status.APPLIED, null, 5, 0));
        assertThat(combined.countedFallback()).isFalse();
    }

    @Test
    void aTranslationWithoutAGlossarySaysNothingAboutTheOthers() {
        assertThat(GlossaryUse.combine(List.of(GlossaryUse.NONE, GlossaryUse.fromOutcome("applied", 3, 0))))
                .isEqualTo(new GlossaryUse(GlossaryUse.Status.APPLIED, null, 3, 0));
        assertThat(GlossaryUse.fromOutcome(null, 3, null)).isEqualTo(GlossaryUse.NONE);
    }

    @Test
    void anUncountedOrWaitingTranslationLeavesTheLanguageUncounted() {
        // Recorded before V44: the status stands, the counts are unknown.
        GlossaryUse uncounted = GlossaryUse.combine(List.of(
                GlossaryUse.fromOutcome("applied", 11, 0), GlossaryUse.fromOutcome("glossary_answer_untranslated", 5, null)));
        assertThat(uncounted).isEqualTo(GlossaryUse.notApplied("glossary_answer_untranslated"));
        assertThat(uncounted.countedFallback()).isFalse();

        // A translation still waiting leaves the texts uncounted, whatever the status says.
        assertThat(GlossaryUse.combine(List.of(
                GlossaryUse.fromOutcome("glossary_sync_failed", 2, 2), GlossaryUse.PENDING)))
                .isEqualTo(GlossaryUse.notApplied("glossary_sync_failed"));
    }

    @Test
    void aWaitingTranslationKeepsTheLanguagePendingRatherThanApplied() {
        // A note never claims what it did not use: a job still waiting may yet go without the glossary.
        assertThat(GlossaryUse.combine(List.of(GlossaryUse.fromOutcome("applied", 11, 0), GlossaryUse.PENDING)))
                .isEqualTo(GlossaryUse.PENDING);
        assertThat(GlossaryUse.combine(List.of(GlossaryUse.PENDING, GlossaryUse.fromOutcome("applied", 11, 0))))
                .isEqualTo(GlossaryUse.PENDING);
        assertThat(GlossaryUse.combine(List.of(GlossaryUse.NONE, GlossaryUse.PENDING, GlossaryUse.APPLIED)))
                .isEqualTo(GlossaryUse.PENDING);
        // Not applied still outranks pending, in either order.
        assertThat(GlossaryUse.combine(List.of(GlossaryUse.PENDING, GlossaryUse.notApplied("unsupported_language_pair"))))
                .isEqualTo(GlossaryUse.notApplied("unsupported_language_pair"));
    }

    @Test
    void countsThatContradictTheStatusAreRefused() {
        assertThatThrownBy(() -> new GlossaryUse(GlossaryUse.Status.APPLIED, null, 5, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GlossaryUse(GlossaryUse.Status.PENDING, null, 5, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GlossaryUse(GlossaryUse.Status.NOT_APPLIED, "glossary_sync_failed", 5, 6))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GlossaryUse(GlossaryUse.Status.NOT_APPLIED, "glossary_sync_failed", 5, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
