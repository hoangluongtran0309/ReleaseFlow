package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.category.CategoryGroup;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

/**
 * One review of a change (ADR-0048): who, when, where from, and what it recorded. Each call to
 * {@link ChangeReviewService#review} adds exactly one, in the change's transaction. The database
 * refuses every update and delete of a row.
 */
@Entity
@Immutable
@Table(name = "change_reviews")
class ChangeReview {

    @Id
    private UUID id;

    @Column(name = "change_id", nullable = false, updatable = false)
    private UUID changeId;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "reviewer_id", nullable = false, updatable = false)
    private UUID reviewerId;

    @Column(name = "reviewer_name", nullable = false, length = 120, updatable = false)
    private String reviewerName;

    @Column(name = "reviewed_at", nullable = false, updatable = false)
    private Instant reviewedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private ChangeReviewOrigin origin;

    @Column(name = "release_id", updatable = false)
    private UUID releaseId;

    @Column(name = "release_version", length = 50, updatable = false)
    private String releaseVersion;

    @Enumerated(EnumType.STRING)
    @Column(length = 10, updatable = false)
    private ChangeReviewDecision decision;

    @Column(columnDefinition = "text", updatable = false)
    private String note;

    @Column(name = "folded_change_id", updatable = false)
    private UUID foldedChangeId;

    @Column(nullable = false, length = 64, updatable = false)
    private String category;

    @Column(name = "category_display_name", nullable = false, length = 120, updatable = false)
    private String categoryDisplayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "category_group", nullable = false, length = 20, updatable = false)
    private CategoryGroup categoryGroup;

    @Column(nullable = false, updatable = false)
    private boolean breaking;

    @Column(nullable = false, updatable = false)
    private boolean security;

    @Column(updatable = false)
    private Boolean corrected;

    protected ChangeReview() {
    }

    /** The review a person just recorded on the change, which carries its outcome. */
    static ChangeReview of(Change change, ReviewOrigin origin, boolean corrected) {
        ChangeReview review = new ChangeReview();
        review.id = UUID.randomUUID();
        review.changeId = change.getId();
        review.organizationId = change.getOrganizationId();
        review.projectId = change.getProjectId();
        review.reviewerId = change.getReviewedBy();
        review.reviewerName = change.getReviewerName();
        review.reviewedAt = change.getReviewedAt();
        review.origin = origin.origin();
        review.releaseId = origin.releaseId();
        review.releaseVersion = origin.releaseVersion();
        review.decision = origin.decision();
        review.note = origin.note();
        review.foldedChangeId = origin.foldedChangeId();
        review.category = change.getCategory().code();
        review.categoryDisplayName = change.getCategory().displayName();
        review.categoryGroup = change.getCategory().group();
        review.breaking = change.isBreaking();
        review.security = change.isSecurity();
        review.corrected = corrected;
        return review;
    }

    UUID getId() {
        return id;
    }

    UUID getChangeId() {
        return changeId;
    }

    /** What the history says about this review, with the folded change's reference when it names one. */
    ChangeReviewView view(String foldedChangeReference) {
        return new ChangeReviewView(reviewerId, reviewerName, reviewedAt, origin, releaseId, releaseVersion, decision,
                note, foldedChangeId, foldedChangeReference,
                new ChangeReviewView.Category(category, categoryDisplayName), breaking, security, corrected);
    }
}
