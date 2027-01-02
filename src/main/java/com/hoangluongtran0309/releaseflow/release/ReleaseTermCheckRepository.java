package com.hoangluongtran0309.releaseflow.release;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface ReleaseTermCheckRepository extends JpaRepository<ReleaseTermCheck, UUID> {

    /** The latest check of each language of a release. */
    @Query(value = """
            SELECT DISTINCT ON (target_language) *
            FROM release_term_checks
            WHERE release_id = :releaseId AND organization_id = :organizationId
            ORDER BY target_language, requested_at DESC, id DESC
            """, nativeQuery = true)
    List<ReleaseTermCheck> findLatest(@Param("releaseId") UUID releaseId, @Param("organizationId") UUID organizationId);

    /** The newest check of each language of a release that succeeded, which a later one that fails leaves standing. */
    @Query(value = """
            SELECT DISTINCT ON (target_language) *
            FROM release_term_checks
            WHERE release_id = :releaseId AND organization_id = :organizationId AND status = 'SUCCEEDED'
            ORDER BY target_language, requested_at DESC, id DESC
            """, nativeQuery = true)
    List<ReleaseTermCheck> findLatestSucceeded(@Param("releaseId") UUID releaseId, @Param("organizationId") UUID organizationId);

    Optional<ReleaseTermCheck> findByIdAndOrganizationId(UUID id, UUID organizationId);

    // SKIP LOCKED lets several workers claim different checks.
    @Query(value = """
            SELECT * FROM release_term_checks
            WHERE status = 'PENDING'
            ORDER BY requested_at
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<ReleaseTermCheck> lockNextPending();

    /** The checks whose worker stopped. */
    @Query(value = """
            SELECT * FROM release_term_checks
            WHERE status = 'RUNNING' AND claimed_at < :staleBefore
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<ReleaseTermCheck> lockStalled(@Param("staleBefore") Instant staleBefore);

    /** The checks nobody can send any more. */
    @Query(value = "SELECT * FROM release_term_checks WHERE status = 'PENDING' FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<ReleaseTermCheck> lockAllPending();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select termCheck from ReleaseTermCheck termCheck where termCheck.id = :id")
    Optional<ReleaseTermCheck> lockById(@Param("id") UUID id);
}
