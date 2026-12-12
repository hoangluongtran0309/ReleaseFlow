package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.category.CategoryRef;
import com.hoangluongtran0309.releaseflow.category.CategoryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/**
 * Records a person's review of one change. The Change Inbox and a release's review both
 * use it, so every review settles a change the same way. The category must be an active
 * category of the Organization's catalog other than Unknown. A request that leaves the
 * security flag out confirms the one the change has (ADR-0037).
 *
 * <p>It is the only way to review a change, and each review adds one row to the change's
 * history, naming where it came from (ADR-0048). The change is locked, and read again under the
 * lock, before the clock is read, so two reviews of one change are ordered in time, the change
 * names the later, and each row says whether it corrected what the change then was.
 */
@Service
public class ChangeReviewService {

    private final LockedChanges lockedChanges;
    private final ChangeReviewRepository reviewRepository;
    private final CategoryService categoryService;
    private final Clock clock;

    ChangeReviewService(
            LockedChanges lockedChanges,
            ChangeReviewRepository reviewRepository,
            CategoryService categoryService,
            Clock clock
    ) {
        this.lockedChanges = lockedChanges;
        this.reviewRepository = reviewRepository;
        this.categoryService = categoryService;
        this.clock = clock;
    }

    @Transactional
    public ChangeView review(
            ReleaseFlowPrincipal reviewer,
            UUID projectId,
            UUID changeId,
            ChangeReviewRequest request,
            ReviewOrigin origin
    ) {
        // Compared with what it is under the lock, not with what this transaction first read.
        Change change = lockedChanges.lock(changeId, reviewer.organizationId(), projectId);
        CategoryRef category = categoryService.find(reviewer.organizationId(), request.getCategory())
                .filter(value -> !value.isUnknown())
                .orElseThrow(InvalidChangeReviewException::new);

        boolean security = request.getSecurity() == null ? change.isSecurity() : request.getSecurity();
        boolean corrected = change.review(category, request.getBreaking(), security, reviewer.userId(),
                reviewer.displayName(), clock.instant());
        reviewRepository.save(ChangeReview.of(change, origin, corrected));
        return ChangeView.from(change);
    }
}
