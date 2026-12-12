package com.hoangluongtran0309.releaseflow.change;

import java.util.UUID;

/**
 * Where a review comes from, as its caller knows it (ADR-0048): the Change Inbox, a release's
 * decision with its action and note, or a fold that carried a tracker change's flags over. A
 * release is named by its ID and its version then.
 */
public record ReviewOrigin(
        ChangeReviewOrigin origin,
        UUID releaseId,
        String releaseVersion,
        ChangeReviewDecision decision,
        String note,
        UUID foldedChangeId
) {

    public static ReviewOrigin inbox() {
        return new ReviewOrigin(ChangeReviewOrigin.INBOX, null, null, null, null, null);
    }

    public static ReviewOrigin releaseDecision(UUID releaseId, String releaseVersion, ChangeReviewDecision decision,
                                               String note) {
        return new ReviewOrigin(ChangeReviewOrigin.RELEASE_DECISION, releaseId, releaseVersion, decision, note, null);
    }

    public static ReviewOrigin releaseFold(UUID releaseId, String releaseVersion, UUID foldedChangeId) {
        return new ReviewOrigin(ChangeReviewOrigin.RELEASE_FOLD, releaseId, releaseVersion, null, null, foldedChangeId);
    }
}
