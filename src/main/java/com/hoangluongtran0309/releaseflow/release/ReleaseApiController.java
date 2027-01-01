package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.change.ChangeSummaryRequest;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}")
public class ReleaseApiController {

    private final ReleaseService releaseService;
    private final ReleaseNoteCorrectionService correctionService;
    private final TermCheckService termCheckService;

    ReleaseApiController(ReleaseService releaseService, ReleaseNoteCorrectionService correctionService,
                         TermCheckService termCheckService) {
        this.releaseService = releaseService;
        this.correctionService = correctionService;
        this.termCheckService = termCheckService;
    }

    @GetMapping("/releases")
    List<ReleaseSummary> list(@AuthenticationPrincipal ReleaseFlowPrincipal principal, @PathVariable UUID projectId) {
        return releaseService.list(principal.organizationId(), projectId);
    }

    @PostMapping("/releases")
    ResponseEntity<ReleaseView> create(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @Valid @RequestBody NewReleaseRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(releaseService.createDraft(principal.organizationId(), projectId, request));
    }

    @GetMapping("/releases/{releaseId}")
    ReleaseView get(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.get(principal.organizationId(), projectId, releaseId);
    }

    @PutMapping("/releases/{releaseId}")
    ReleaseView edit(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody ReleaseRequest request
    ) {
        return releaseService.edit(principal, projectId, releaseId, request);
    }

    @DeleteMapping("/releases/{releaseId}")
    ResponseEntity<Void> discard(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        releaseService.discard(principal.organizationId(), projectId, releaseId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/releases/{releaseId}/schedule")
    ReleaseView schedule(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @RequestBody ReleaseScheduleRequest request
    ) {
        return releaseService.schedule(principal.organizationId(), projectId, releaseId, request);
    }

    @GetMapping("/releases/{releaseId}/available-changes")
    List<ChangeView> availableChanges(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.availableChanges(principal.organizationId(), projectId, releaseId);
    }

    @PostMapping("/releases/{releaseId}/changes")
    ReleaseView addChanges(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody ReleaseChangesRequest request
    ) {
        return releaseService.addChanges(principal.organizationId(), projectId, releaseId, request);
    }

    // Removes a change from a draft, or rejects it while the release is in review.
    @DeleteMapping("/releases/{releaseId}/changes/{changeId}")
    ReleaseView removeChange(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID changeId
    ) {
        return releaseService.removeChange(principal.organizationId(), projectId, releaseId, changeId);
    }

    @PostMapping("/releases/{releaseId}/request-review")
    ReleaseView requestReview(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.requestReview(principal.organizationId(), projectId, releaseId);
    }

    @PutMapping("/releases/{releaseId}/changes/{changeId}/decision")
    ReleaseView decide(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID changeId,
            @Valid @RequestBody ReleaseDecisionRequest request
    ) {
        return releaseService.decide(principal, projectId, releaseId, changeId, request);
    }

    // ADR-0041: show a linked issue's open status in the notes, as the person saw it.
    @PostMapping("/releases/{releaseId}/linked-issues/acceptance")
    ReleaseView acceptLinkedIssueStatus(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody LinkedIssueAcceptanceRequest request
    ) {
        return releaseService.acceptLinkedIssueStatus(principal, projectId, releaseId, request);
    }

    // ADR-0041: accept or dismiss folding a tracker change into a code change of the release.
    @PutMapping("/releases/{releaseId}/folding-suggestions/{trackerChangeId}/decision")
    ReleaseView decideFold(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID trackerChangeId,
            @Valid @RequestBody FoldDecisionRequest request
    ) {
        return releaseService.decideFold(principal, projectId, releaseId, trackerChangeId, request);
    }

    // ADR-0041, amended 2026-11-30: a reviewer folds a tracker change into a code change they chose.
    @PostMapping("/releases/{releaseId}/folds")
    ReleaseView chooseFold(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody ChosenFoldRequest request
    ) {
        return releaseService.chooseFold(principal, projectId, releaseId, request);
    }

    @PostMapping("/releases/{releaseId}/approve")
    ReleaseView approve(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.approve(principal, projectId, releaseId);
    }

    @PostMapping("/releases/{releaseId}/return-to-draft")
    ReleaseView returnToDraft(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.returnToDraft(principal.organizationId(), projectId, releaseId);
    }

    @PostMapping("/releases/{releaseId}/publish")
    ReleaseView publish(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.publish(principal, projectId, releaseId);
    }

    // Starts the failed translations of an approved release over.
    @PostMapping("/releases/{releaseId}/translations/retry")
    ReleaseView retryTranslations(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.retryTranslations(principal.organizationId(), projectId, releaseId);
    }

    // ADR-0049: what a term check would send in each language, and the latest one.
    @GetMapping("/releases/{releaseId}/term-checks")
    TermChecksView termChecks(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return termCheckService.view(principal.organizationId(), projectId, releaseId);
    }

    @PostMapping("/releases/{releaseId}/term-checks")
    ResponseEntity<TermChecksView> requestTermCheck(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @Valid @RequestBody TermCheckRequest request
    ) {
        termCheckService.request(principal, projectId, releaseId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(termCheckService.view(principal.organizationId(), projectId, releaseId));
    }

    // A person's summary and narratives for one change, during review or after approval.
    @PutMapping("/releases/{releaseId}/changes/{changeId}/summary")
    ReleaseView editSummary(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID changeId,
            @Valid @RequestBody ChangeSummaryRequest request
    ) {
        return releaseService.editSummary(principal, projectId, releaseId, changeId, request);
    }

    @GetMapping("/releases/{releaseId}/notes")
    List<AudienceNoteView> notes(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.notes(principal.organizationId(), projectId, releaseId);
    }

    @GetMapping("/releases/{releaseId}/note-previews")
    List<AudienceNotePreview> notePreviews(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId
    ) {
        return releaseService.previewNotes(principal.organizationId(), projectId, releaseId);
    }

    @PutMapping("/releases/{releaseId}/notes/{noteId}")
    ReleaseView editNote(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId,
            @Valid @RequestBody ReleaseNoteRequest request
    ) {
        return releaseService.editNote(principal, projectId, releaseId, noteId, request);
    }

    @GetMapping("/releases/{releaseId}/notes/{noteId}/revisions")
    List<ReleaseNoteRevisionView> noteRevisions(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId
    ) {
        return releaseService.noteRevisions(principal.organizationId(), projectId, releaseId, noteId);
    }

    @GetMapping("/releases/{releaseId}/notes/{noteId}/revisions/{revision}")
    ReleaseNoteRevisionView noteRevision(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId,
            @PathVariable int revision
    ) {
        return releaseService.noteRevision(principal.organizationId(), projectId, releaseId, noteId, revision);
    }

    // ADR-0046: what rendering, or translating, the note again gives now.
    @GetMapping("/releases/{releaseId}/notes/{noteId}/correction-preview")
    ReleaseNoteCorrectionService.CorrectionPreview correctionPreview(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId,
            @RequestParam String origin
    ) {
        if (ReleaseNoteRevisionView.Origin.RENDERED.name().equals(origin)) {
            return correctionService.previewRendered(principal.organizationId(), projectId, releaseId, noteId);
        }
        if (ReleaseNoteRevisionView.Origin.TRANSLATED.name().equals(origin)) {
            return correctionService.previewTranslated(principal.organizationId(), projectId, releaseId, noteId);
        }
        throw new InvalidCorrectionOriginException();
    }

    // ADR-0046, amended 2026-12-13: an administrator sends a published note's missing texts to DeepL.
    @PostMapping("/releases/{releaseId}/notes/{noteId}/translations")
    ResponseEntity<NoteTranslationView> translateNote(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId,
            @Valid @RequestBody NoteTranslationRequest request
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(correctionService.requestTranslation(principal, projectId, releaseId, noteId, request));
    }

    // ADR-0046: an administrator corrects a published note, by hand, rendered again, or translated again.
    @PostMapping("/releases/{releaseId}/notes/{noteId}/revisions")
    ResponseEntity<ReleaseNoteRevisionView> correctNote(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId,
            @Valid @RequestBody NoteCorrectionRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(correctionService.correct(principal, projectId, releaseId, noteId, request));
    }

    // Also linked from the release pages, so a signed-in browser downloads the file directly.
    @GetMapping("/releases/{releaseId}/notes/{noteId}/download")
    ResponseEntity<String> downloadNote(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID releaseId,
            @PathVariable UUID noteId,
            @RequestParam(required = false) String revision
    ) {
        ReleaseNoteFile file = releaseService.noteFile(principal.organizationId(), projectId, releaseId, noteId,
                NoteRevisionNumber.parse(revision));
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName())
                        .build()
                        .toString())
                .body(file.content());
    }

    @GetMapping("/release-assignments")
    List<ReleaseAssignment> assignments(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId
    ) {
        return releaseService.assignments(principal.organizationId(), projectId);
    }
}
