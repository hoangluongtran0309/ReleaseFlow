package com.hoangluongtran0309.releaseflow.change;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.UUID;

/**
 * One review in a change's history (ADR-0048), newest first where a list holds them. The fields
 * that do not apply to its origin are null; {@code corrected} is null only for a review recorded
 * before history began. The reviewer's name, the category's display name, the version, and the
 * note stay as recorded.
 */
public record ChangeReviewView(
        UUID reviewerId,
        String reviewerName,
        Instant reviewedAt,
        ChangeReviewOrigin origin,
        UUID releaseId,
        String releaseVersion,
        ChangeReviewDecision decision,
        String note,
        UUID foldedChangeId,
        // How the pages name the folded change; the API gives its ID.
        @JsonIgnore String foldedChangeReference,
        Category category,
        boolean breaking,
        boolean security,
        Boolean corrected
) {

    /** The category the review recorded, as its snapshot then. */
    public record Category(String code, String displayName) {
    }
}
