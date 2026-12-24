package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class ChangeApiController {

    private final ChangeInboxService inboxService;
    private final ChangeAiClassificationService aiClassificationService;
    private final ChangeReviewService reviewService;
    private final DuplicateCandidateService duplicateService;
    private final ChangeExclusionService exclusionService;
    private final ChangePlacements placements;

    ChangeApiController(
            ChangeInboxService inboxService,
            ChangeAiClassificationService aiClassificationService,
            ChangeReviewService reviewService,
            DuplicateCandidateService duplicateService,
            ChangeExclusionService exclusionService,
            ChangePlacements placements
    ) {
        this.exclusionService = exclusionService;
        this.placements = placements;
        this.inboxService = inboxService;
        this.aiClassificationService = aiClassificationService;
        this.reviewService = reviewService;
        this.duplicateService = duplicateService;
    }

    @GetMapping("/api/projects/{projectId}/changes")
    List<ChangeView> list(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String context,
            @RequestParam(required = false) String release
    ) {
        return inboxService.list(principal.organizationId(), projectId, ChangeFilter.parse(category, status, context, release));
    }

    @GetMapping("/api/projects/{projectId}/duplicate-candidates")
    List<DuplicateCandidateView> duplicates(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @RequestParam(required = false) DuplicateCandidateStatus status
    ) {
        return duplicateService.list(principal.organizationId(), projectId, status);
    }

    // Records a person's conclusion; the changes themselves are never merged or reviewed.
    @PostMapping("/api/projects/{projectId}/duplicate-candidates/{candidateId}/decision")
    DuplicateCandidateView decideDuplicate(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID candidateId,
            @Valid @RequestBody DuplicateDecisionRequest request
    ) {
        return duplicateService.decide(principal, projectId, candidateId, request);
    }

    @PostMapping("/api/projects/{projectId}/changes/{changeId}/review")
    ChangeView review(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID changeId,
            @Valid @RequestBody ChangeReviewRequest request
    ) {
        return placed(principal, projectId, reviewService.review(principal, projectId, changeId, request, ReviewOrigin.inbox()));
    }

    @PostMapping("/api/projects/{projectId}/changes/{changeId}/exclusion")
    ChangeView exclude(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID changeId,
            @Valid @RequestBody ChangeExclusionRequest request
    ) {
        return placed(principal, projectId, exclusionService.exclude(principal, projectId, changeId, request));
    }

    @DeleteMapping("/api/projects/{projectId}/changes/{changeId}/exclusion")
    ChangeView include(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID changeId
    ) {
        return placed(principal, projectId, exclusionService.include(principal, projectId, changeId));
    }

    /**
     * Asks the AI for the narratives this change lacks for active audiences, and writes only
     * those (ADR-0044). Made only when a person asks.
     */
    @PostMapping("/api/projects/{projectId}/changes/{changeId}/missing-narratives")
    ChangeView requestMissingNarratives(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID changeId
    ) {
        return placed(principal, projectId,
                aiClassificationService.requestMissingNarratives(principal.organizationId(), projectId, changeId));
    }

    @PostMapping("/api/projects/{projectId}/changes/{changeId}/ai-classification")
    ChangeView classifyWithAi(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID projectId,
            @PathVariable UUID changeId
    ) {
        return placed(principal, projectId, aiClassificationService.classify(principal.organizationId(), projectId, changeId));
    }

    // Every change the API returns says where it went (ADR-0041, amended 2026-11-30).
    private ChangeView placed(ReleaseFlowPrincipal principal, UUID projectId, ChangeView change) {
        return placements.place(principal.organizationId(), projectId, change);
    }
}
