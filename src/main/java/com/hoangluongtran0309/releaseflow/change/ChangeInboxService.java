package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.project.ProjectService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Read access to a Project's changes, for the Change Inbox and for other capabilities.
 * Every query is scoped by Organization and Project.
 */
@Service
public class ChangeInboxService {

    private final ProjectService projectService;
    private final ChangeRepository changeRepository;
    private final ChangePlacements placements;
    private final ChangeReviewHistory reviewHistory;

    ChangeInboxService(
            ProjectService projectService,
            ChangeRepository changeRepository,
            ChangePlacements placements,
            ChangeReviewHistory reviewHistory
    ) {
        this.projectService = projectService;
        this.changeRepository = changeRepository;
        this.placements = placements;
        this.reviewHistory = reviewHistory;
    }

    @Transactional(readOnly = true)
    List<ChangeView> list(UUID organizationId, UUID projectId, ChangeFilter filter) {
        // Rejects another tenant's Project as not found instead of returning an empty inbox.
        projectService.get(organizationId, projectId);
        // Each card says where its change went (ADR-0041, amended 2026-11-30), and every review
        // of it (ADR-0048).
        return reviewHistory.attach(organizationId, projectId, placements.place(organizationId, projectId, changeRepository.findInbox(
                        organizationId,
                        projectId,
                        filter.category(),
                        filter.needsReview(),
                        filter.reviewed(),
                        filter.insufficientContext(),
                        filter.excluded()
                )
                .stream()
                .map(ChangeView::from)
                .toList()));
    }

    /** One change of the Project; another tenant's Project or change is reported as not found. */
    @Transactional(readOnly = true)
    ChangeView get(UUID organizationId, UUID projectId, UUID changeId) {
        projectService.get(organizationId, projectId);
        return changeRepository.findByIdAndOrganizationIdAndProjectId(changeId, organizationId, projectId)
                .map(ChangeView::from)
                .orElseThrow(ChangeNotFoundException::new);
    }

    /** What the workspace overview says about this Project, read as counts, not as rows. */
    @Transactional(readOnly = true)
    public ChangeCounts counts(UUID organizationId, UUID projectId) {
        return changeRepository.countInbox(organizationId, projectId);
    }

    /**
     * Changes that have finished processing and were not excluded from releases, oldest
     * merge first. They may still need review; a release's review settles them before it
     * can be approved.
     */
    @Transactional(readOnly = true)
    public List<ChangeView> releasableChanges(UUID organizationId, UUID projectId) {
        return changeRepository
                .findAllByOrganizationIdAndProjectIdAndProcessingStatusAndExcludedAtIsNullOrderByMergedAtAscIdAsc(
                        organizationId,
                        projectId,
                        ProcessingStatus.COMPLETED
                )
                .stream()
                .map(ChangeView::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ChangeView> changes(UUID organizationId, UUID projectId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return changeRepository
                .findAllByOrganizationIdAndProjectIdAndIdInOrderByMergedAtAscIdAsc(organizationId, projectId, ids)
                .stream()
                .map(ChangeView::from)
                .toList();
    }
}
