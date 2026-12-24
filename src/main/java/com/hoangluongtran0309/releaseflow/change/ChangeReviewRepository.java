package com.hoangluongtran0309.releaseflow.change;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

interface ChangeReviewRepository extends JpaRepository<ChangeReview, UUID> {

    /**
     * Every review of these changes, newest first, each with the tracker change a fold names, or
     * null: one query for a page or a response (ADR-0048).
     */
    @Query("""
            select review, folded from ChangeReview review
            left join Change folded on folded.id = review.foldedChangeId
                and folded.organizationId = review.organizationId and folded.projectId = review.projectId
            where review.organizationId = :organizationId and review.projectId = :projectId
                and review.changeId in :changeIds
            order by review.reviewedAt desc, review.id
            """)
    List<Object[]> findHistory(
            @Param("organizationId") UUID organizationId,
            @Param("projectId") UUID projectId,
            @Param("changeIds") Collection<UUID> changeIds
    );
}
