package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.change.AiStatus;
import com.hoangluongtran0309.releaseflow.change.AudienceNarrative;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.change.ChangedFileStatus;
import com.hoangluongtran0309.releaseflow.change.ClassificationSource;
import com.hoangluongtran0309.releaseflow.change.NeutralSummary;
import com.hoangluongtran0309.releaseflow.change.ProcessingStatus;
import com.hoangluongtran0309.releaseflow.change.Relevance;
import com.hoangluongtran0309.releaseflow.support.TestCategories;
import com.hoangluongtran0309.releaseflow.translation.TranslationState.Status;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ReleaseNoteWriterTest {

    @Test
    void aNoteIsOnlyAsReadyAsItsLeastReadyChange() {
        assertThat(ReleaseNoteWriter.worse(Status.READY, Status.READY)).isEqualTo(Status.READY);
        assertThat(ReleaseNoteWriter.worse(Status.READY, Status.PENDING)).isEqualTo(Status.PENDING);
        assertThat(ReleaseNoteWriter.worse(Status.PENDING, Status.FAILED)).isEqualTo(Status.FAILED);
        assertThat(ReleaseNoteWriter.worse(Status.FAILED, Status.READY)).isEqualTo(Status.FAILED);
    }

    @Test
    void aRetiredAudiencesNarrativeIsNotTranslatedAndNoneRetiredChangesNothing() {
        ChangeView change = change(new NeutralSummary("Tables export as CSV.", "Users asked.", "", ""), Map.of(
                "operator", new AudienceNarrative(Relevance.BRIEF, "Exports queue in the background.", "Watch the queue."),
                "support", new AudienceNarrative(Relevance.FULL, "Exports are here.", "Point customers to the button.")));

        // With nothing retired, the texts are exactly what they always were (ADR-0044).
        assertThat(ReleaseNoteWriter.texts(change, Set.of())).isEqualTo(ReleaseNoteWriter.texts(change));
        assertThat(ReleaseNoteWriter.texts(change, Set.of("support")))
                .containsKeys("whatChanged", "narrative.operator", "headline.operator")
                .doesNotContainKeys("narrative.support", "headline.support");
    }

    // ADR-0035, amended 2026-12-23: a sentence left out of a narrative is kept for reviewers and
    // never sent to DeepL, so neither the texts nor a translation hold it.
    @Test
    void aSentenceLeftOutOfANarrativeIsNeverTranslated() {
        ChangeView change = change(new NeutralSummary("Tables export as CSV.", "Users asked.", "", ""), Map.of(
                "operator", new AudienceNarrative(Relevance.FULL, "", "Watch the queue.",
                        "No operational changes are required.", "exports queue in the background")));

        Map<String, String> texts = ReleaseNoteWriter.texts(change);
        assertThat(texts).containsEntry("narrative.operator", "Watch the queue.");
        assertThat(texts.values()).noneMatch(text -> text.contains("No operational changes"));
        assertThat(ReleaseNoteWriter.translated(change, texts, "vi").audienceNarrative("operator").leftOut()).isNull();
        assertThat(ReleaseNoteWriter.translated(change, texts, "vi").audienceNarrative("operator").evidence()).isNull();
    }

    @Test
    void translatesTheSummaryAndEveryHeadlineAndNarrative() {
        ChangeView change = change(new NeutralSummary("Tables export as CSV.", "Users asked.", "", ""), Map.of(
                "operator", new AudienceNarrative(Relevance.BRIEF, "Exports queue in the background.", "Watch the queue."),
                "end_user", new AudienceNarrative(Relevance.NONE, "", "")));

        Map<String, String> texts = ReleaseNoteWriter.texts(change);
        assertThat(texts).containsExactly(
                Map.entry("whatChanged", "Tables export as CSV."),
                Map.entry("whyChanged", "Users asked."),
                Map.entry("technicalDetail", ""),
                Map.entry("migrationStep", ""),
                Map.entry("limitations", ""),
                Map.entry("narrative.end_user", ""),
                Map.entry("headline.end_user", ""),
                Map.entry("narrative.operator", "Watch the queue."),
                Map.entry("headline.operator", "Exports queue in the background.")
        );

        Map<String, String> translated = new LinkedHashMap<>(texts);
        translated.replaceAll((key, text) -> text.isEmpty() ? text : "[VI] " + text);
        ChangeView vietnamese = ReleaseNoteWriter.translated(change, translated, "vi");
        assertThat(vietnamese.neutralSummary())
                .isEqualTo(new NeutralSummary("[VI] Tables export as CSV.", "[VI] Users asked.", "", ""));
        // A relevance is not text: the translation keeps the source's.
        assertThat(vietnamese.audienceNarrative("operator")).isEqualTo(
                new AudienceNarrative(Relevance.BRIEF, "[VI] Exports queue in the background.", "[VI] Watch the queue."));
        assertThat(vietnamese.audienceNarrative("end_user")).isEqualTo(new AudienceNarrative(Relevance.NONE, "", ""));
        assertThat(vietnamese.contentLanguage()).isEqualTo("vi");
        assertThat(vietnamese.id()).isEqualTo(change.id());
        assertThat(vietnamese.title()).isEqualTo(change.title());
    }

    private static ChangeView change(NeutralSummary summary, Map<String, AudienceNarrative> narratives) {
        return new ChangeView(
                UUID.randomUUID(), 1, "feat: add export", null, "mai-dev", List.of(), "main", "a".repeat(40),
                Instant.parse("2026-09-01T10:00:00Z"), "https://github.com/acme/releaseflow/pull/1",
                TestCategories.FEATURE.code(), TestCategories.FEATURE.displayName(), TestCategories.FEATURE.group(),
                false, false, false, List.of(), ClassificationSource.RULES, AiStatus.SUCCEEDED, null, null, false, null, null,
                null, ProcessingStatus.COMPLETED, ChangedFileStatus.COLLECTED, null, List.of(), List.of(), List.of(), summary, "en", null,
                narratives, null, null, null, null, null, null, null, null, null
        );
    }
}
