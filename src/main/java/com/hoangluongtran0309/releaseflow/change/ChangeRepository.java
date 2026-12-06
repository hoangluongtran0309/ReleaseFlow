package com.hoangluongtran0309.releaseflow.change;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface ChangeRepository extends JpaRepository<Change, UUID> {

    boolean existsBySourceIdAndExternalId(UUID sourceId, String externalId);

    Optional<Change> findByIdAndOrganizationIdAndProjectId(UUID id, UUID organizationId, UUID projectId);

    // Held while a change is excluded or included, so a release adding it waits (V29).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select change from Change change
            where change.id = :id and change.organizationId = :organizationId and change.projectId = :projectId
            """)
    Optional<Change> lockByIdAndOrganizationIdAndProjectId(
            @Param("id") UUID id,
            @Param("organizationId") UUID organizationId,
            @Param("projectId") UUID projectId
    );

    /** Whether any release, of any status, holds the change. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM release_changes WHERE change_id = :changeId AND organization_id = :organizationId)
            """, nativeQuery = true)
    boolean inAnyRelease(@Param("changeId") UUID changeId, @Param("organizationId") UUID organizationId);

    /**
     * Where each change of the Project is (ADR-0041, amended 2026-11-30): change, release, its
     * version, status, and publication time. A change is in at most one release.
     */
    @Query(value = """
            SELECT rc.change_id, r.id, r.version, r.status, r.published_at
            FROM release_changes rc
            JOIN releases r ON r.id = rc.release_id AND r.organization_id = rc.organization_id
            WHERE rc.organization_id = :organizationId AND rc.project_id = :projectId
            """, nativeQuery = true)
    List<Object[]> findReleasePlacements(@Param("organizationId") UUID organizationId, @Param("projectId") UUID projectId);

    /**
     * Every accepted fold of the Project, oldest first: tracker change, release, its version, code
     * change, removal, reason, who decided it, and when.
     */
    @Query(value = """
            SELECT f.tracker_change_id, f.release_id, r.version, f.code_change_id, f.removal, f.reason,
                   f.decider_name, f.decided_at
            FROM release_fold_decisions f
            JOIN releases r ON r.id = f.release_id AND r.organization_id = f.organization_id
            WHERE f.organization_id = :organizationId AND f.project_id = :projectId AND f.decision = 'ACCEPTED'
            ORDER BY f.decided_at, f.release_id, f.tracker_change_id
            """, nativeQuery = true)
    List<Object[]> findAcceptedFolds(@Param("organizationId") UUID organizationId, @Param("projectId") UUID projectId);

    List<Change> findAllByOrganizationIdAndProjectIdAndProcessingStatusAndExcludedAtIsNullOrderByMergedAtAscIdAsc(
            UUID organizationId,
            UUID projectId,
            ProcessingStatus processingStatus
    );

    List<Change> findAllByOrganizationIdAndProjectIdAndIdInOrderByMergedAtAscIdAsc(
            UUID organizationId,
            UUID projectId,
            Collection<UUID> ids
    );

    List<Change> findTop500ByOrganizationIdAndProjectIdAndProcessingStatusAndIdNotAndReceivedAtAfterOrderByReceivedAtDescIdDesc(
            UUID organizationId,
            UUID projectId,
            ProcessingStatus processingStatus,
            UUID id,
            Instant receivedAfter
    );

    @Query("""
            select new com.hoangluongtran0309.releaseflow.change.ChangeCounts(
                       count(change),
                       coalesce(sum(case when change.needsReview = true and change.excludedAt is null then 1 else 0 end), 0),
                       coalesce(sum(case when change.breaking = true then 1 else 0 end), 0))
            from Change change
            where change.organizationId = :organizationId
              and change.projectId = :projectId
            """)
    ChangeCounts countInbox(
            @Param("organizationId") UUID organizationId,
            @Param("projectId") UUID projectId
    );

    @Query("""
            select change from Change change
            where change.organizationId = :organizationId
              and change.projectId = :projectId
              and (:category is null or change.category = :category)
              and (:needsReview is null or change.needsReview = :needsReview)
              and (:insufficientContext = false
                   or change.contextStatus = com.hoangluongtran0309.releaseflow.change.ContextStatus.INSUFFICIENT)
              and (:reviewed is null
                   or (:reviewed = true and change.reviewedAt is not null)
                   or (:reviewed = false and change.reviewedAt is null))
              and (:excluded = false or change.excludedAt is not null)
            order by change.mergedAt desc, change.id desc
            """)
    List<Change> findInbox(
            @Param("organizationId") UUID organizationId,
            @Param("projectId") UUID projectId,
            @Param("category") String category,
            @Param("needsReview") Boolean needsReview,
            @Param("reviewed") Boolean reviewed,
            @Param("insufficientContext") boolean insufficientContext,
            @Param("excluded") boolean excluded
    );
}
