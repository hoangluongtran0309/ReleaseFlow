package com.hoangluongtran0309.releaseflow.change;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads every review of a list of changes (ADR-0048), in one query, from the rows of the changes'
 * own Organization and Project. Every member reads it, as every member reads the changes.
 */
@Service
public class ChangeReviewHistory {

    private final ChangeReviewRepository reviewRepository;

    ChangeReviewHistory(ChangeReviewRepository reviewRepository) {
        this.reviewRepository = reviewRepository;
    }

    /** The same changes, in the same order, each with its reviews, newest first. */
    @Transactional(readOnly = true)
    public List<ChangeView> attach(UUID organizationId, UUID projectId, List<ChangeView> changes) {
        if (changes.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<ChangeReviewView>> reviews = new HashMap<>();
        Map<UUID, String> references = new HashMap<>();
        for (Object[] row : reviewRepository.findHistory(organizationId, projectId,
                changes.stream().map(ChangeView::id).toList())) {
            ChangeReview review = (ChangeReview) row[0];
            Change folded = (Change) row[1];
            String reference = folded == null ? null
                    : references.computeIfAbsent(folded.getId(), id -> ChangeView.from(folded).reference());
            reviews.computeIfAbsent(review.getChangeId(), id -> new ArrayList<>()).add(review.view(reference));
        }
        return changes.stream()
                .map(change -> change.withReviews(reviews.getOrDefault(change.id(), List.of())))
                .toList();
    }
}
