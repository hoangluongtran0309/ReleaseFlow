package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.audience.AudienceView;
import com.hoangluongtran0309.releaseflow.automation.PublicationActionPreview;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.change.MissingNarrative;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import com.hoangluongtran0309.releaseflow.translation.GlossaryUse;
import com.hoangluongtran0309.releaseflow.translation.TranslationState;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A release as shown to users. {@code notes} holds the stored note of each audience,
 * written at approval. {@code preview} groups the live changes of an unpublished
 * release; for a release published before audiences existed, {@code preview} and
 * {@code markdown} come from its legacy snapshot instead. {@code decisions} holds the
 * review decision on each change that has one. {@code glossaries} says, for each note
 * language whose pair has a glossary, whether its notes' translations used it.
 * {@code previousVersion} is the version of {@code previousReleaseId}, the published
 * release this one follows, which the notes compare against (ADR-0037).
 * {@code linkedIssues} holds each linked issue of its changes as of review, and
 * {@code linkedIssueRead} the state of reading them ({@code null} before a review was
 * requested); {@code foldingSuggestions} holds, while in review, each tracker change a
 * code change of the release may carry, and {@code foldDecisions} what people decided
 * (ADR-0041). {@code summaryChange} and {@code upgradeGuideChange} say who last changed the
 * summary or the upgrade guide link after approval, and when, or are null (ADR-0047).
 */
public record ReleaseView(
        UUID id,
        UUID projectId,
        String version,
        String summary,
        ReleaseStatus status,
        Instant createdAt,
        Instant updatedAt,
        Instant plannedReleaseAt,
        String upgradeGuideUrl,
        UUID previousReleaseId,
        String previousVersion,
        List<ChangeView> changes,
        List<ReleaseDecisionView> decisions,
        int reviewedCount,
        List<ReleaseNoteSection> preview,
        Instant approvedAt,
        String approverName,
        Instant publishedAt,
        String publisherName,
        String markdown,
        List<AudienceNoteView> notes,
        List<PublicationActionPreview.Warning> publicationActionWarnings,
        List<ReleaseGlossaryView> glossaries,
        List<LinkedIssueStatusView> linkedIssues,
        String linkedIssueRead,
        List<FoldingSuggestion> foldingSuggestions,
        List<FoldDecisionView> foldDecisions,
        List<MissingNarrative> missingNarratives,
        ChangeAfterApproval summaryChange,
        ChangeAfterApproval upgradeGuideChange
) {

    public ReleaseView {
        changes = List.copyOf(changes);
        decisions = List.copyOf(decisions);
        preview = List.copyOf(preview);
        notes = List.copyOf(notes);
        publicationActionWarnings = List.copyOf(publicationActionWarnings);
        glossaries = List.copyOf(glossaries);
        linkedIssues = List.copyOf(linkedIssues);
        foldingSuggestions = List.copyOf(foldingSuggestions);
        foldDecisions = List.copyOf(foldDecisions);
        missingNarratives = List.copyOf(missingNarratives);
    }

    /** Keep the same rule and action order on the page as in the flat API list. */
    public Map<UUID, List<PublicationActionPreview.Warning>> warningsByRule() {
        return publicationActionWarnings.stream().collect(Collectors.groupingBy(
                PublicationActionPreview.Warning::ruleId, LinkedHashMap::new, Collectors.toList()));
    }

    /** Who changed a field after the release was approved, under their name then, and when. */
    public record ChangeAfterApproval(String name, Instant at) {

        static ChangeAfterApproval of(String name, Instant at) {
            return name == null ? null : new ChangeAfterApproval(name, at);
        }
    }

    /**
     * The notes a person edited that still show the text from before the latest change of the
     * summary or the upgrade guide link (ADR-0047). A note edited by a person after that change
     * was written from the new text, so it is not listed. The time compared is the person's own
     * edit, never the note's update time, which a re-render also moves.
     */
    public List<AudienceNoteView> notesShowingEarlierText() {
        Instant latest = latestChangeAfterApproval();
        if (latest == null) {
            return List.of();
        }
        return notes.stream()
                .filter(note -> !note.autoRerender())
                .filter(note -> note.lastEditedAt() == null || note.lastEditedAt().isBefore(latest))
                .toList();
    }

    private Instant latestChangeAfterApproval() {
        Instant summary = summaryChange == null ? null : summaryChange.at();
        Instant link = upgradeGuideChange == null ? null : upgradeGuideChange.at();
        if (summary == null) {
            return link;
        }
        return link == null || summary.isAfter(link) ? summary : link;
    }

    /** The linked issues still open while their change ships, whose status nobody accepted (ADR-0041). */
    public List<LinkedIssueStatusView> openLinkedIssues() {
        return linkedIssues.stream().filter(LinkedIssueStatusView::warning).toList();
    }

    /**
     * The linked issues still open while their change ships, whose status a person accepted
     * showing, so the notes print it (ADR-0041).
     */
    public List<LinkedIssueStatusView> acceptedLinkedIssues() {
        return linkedIssues.stream().filter(issue -> issue.open() && issue.accepted()).toList();
    }

    /** The folding suggestions for one tracker change of this release. */
    public List<FoldingSuggestion> foldingSuggestionsFor(UUID trackerChangeId) {
        return foldingSuggestions.stream().filter(suggestion -> suggestion.trackerChangeId().equals(trackerChangeId)).toList();
    }

    /**
     * The decision that folded a tracker change into a code change, if there was one. A tracker
     * change may also have a dismissal (amended 2026-11-30); only the acceptance folded it.
     */
    public FoldDecisionView foldDecisionFor(UUID trackerChangeId) {
        return foldDecisions.stream().filter(decision -> decision.trackerChangeId().equals(trackerChangeId)
                        && decision.decision() == ReleaseFoldDecision.Decision.ACCEPTED)
                .findFirst().orElse(null);
    }

    /** The accepted folds into one code change of this release, in the order they were decided. */
    public List<FoldDecisionView> foldsInto(UUID codeChangeId) {
        return foldDecisions.stream().filter(decision -> decision.codeChangeId().equals(codeChangeId)
                && decision.decision() == ReleaseFoldDecision.Decision.ACCEPTED).toList();
    }

    /** Whether a change of this release is a tracker change, which a reviewer may fold. */
    public boolean tracker(ChangeView change) {
        return change.sourceType() == SourceType.JIRA || change.sourceType() == SourceType.LINEAR;
    }

    /** The code changes of this release, which a tracker change can be folded into. */
    public List<ChangeView> codeChanges() {
        return changes.stream().filter(change -> !tracker(change)).toList();
    }

    /**
     * What folding this tracker change into that code change would do to its flags, as a bundle
     * key, or null when it changes none. A code change still Unknown would need a category first.
     */
    public String foldChoiceKey(ChangeView tracker, ChangeView code) {
        boolean breaking = tracker.breaking() && !code.breaking();
        boolean security = tracker.security() && !code.security();
        if (!breaking && !security) {
            return null;
        }
        if (code.unknownCategory()) {
            return "ui.release.foldChoiceClassifyFirst";
        }
        return breaking && security ? "ui.release.foldChoiceBoth"
                : breaking ? "ui.release.foldChoiceBreaking" : "ui.release.foldChoiceSecurity";
    }

    /**
     * One entry per note language, from the notes that follow their templates, which all
     * share the language's translations; a language's notes that a person wrote say nothing.
     */
    static List<ReleaseGlossaryView> glossaries(List<AudienceNoteView> notes) {
        Map<String, ReleaseGlossaryView> byLanguage = new LinkedHashMap<>();
        for (AudienceNoteView note : notes) {
            if (note.autoRerender() && note.glossaryStatus() != GlossaryUse.Status.NONE) {
                byLanguage.putIfAbsent(note.language(),
                        new ReleaseGlossaryView(note.language(), note.glossaryStatus(), note.glossaryReason(),
                                note.glossaryTexts(), note.glossaryTextsWithoutGlossary()));
            }
        }
        return List.copyOf(byLanguage.values());
    }

    /**
     * Each active audience's narrative of a change, in the given order, as its note will read it:
     * review evidence only (#111), computed from what the page already holds.
     */
    public List<ReleaseNarrativeRow> narrativeRows(ChangeView change, List<AudienceView> audiences) {
        return audiences.stream().map(audience -> ReleaseNarrativeRow.of(change, audience)).toList();
    }

    /** What the change's narratives panel shows of its description, or null when it has none (#111). */
    public DescriptionExcerpt descriptionExcerpt(ChangeView change) {
        return DescriptionExcerpt.of(change.description());
    }

    /** The decision on a change of this release, or {@code null} if it has none yet. */
    public ReleaseDecisionView decision(UUID changeId) {
        return decisions.stream().filter(decision -> decision.changeId().equals(changeId)).findFirst().orElse(null);
    }

    /** Whether a person has to write a change's summary before the release is approved. */
    public boolean needsSummary(UUID changeId) {
        return changes.stream()
                .filter(change -> change.id().equals(changeId))
                .anyMatch(ReleaseNotePreview::needsSummary);
    }

    public boolean breaking() {
        return changes.stream().anyMatch(ChangeView::breaking);
    }

    /** A release published before audiences existed, shown from its single legacy note. */
    public boolean legacyNote() {
        return markdown != null;
    }

    /** Whether every stored note is ready, so the release can be published. */
    public boolean translationsReady() {
        return notes.stream().allMatch(note -> note.translationStatus() == TranslationState.Status.READY);
    }

    public long notesTranslating() {
        return notes.stream().filter(note -> note.translationStatus() == TranslationState.Status.PENDING).count();
    }

    public long notesUntranslated() {
        return notes.stream().filter(note -> note.translationStatus() == TranslationState.Status.FAILED).count();
    }

    public boolean fullyReviewed() {
        return !changes.isEmpty() && reviewedCount == changes.size();
    }
}
