package com.hoangluongtran0309.releaseflow.automation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface AutomationActionRunRepository extends JpaRepository<AutomationActionRun, UUID> {

    List<AutomationActionRun> findAllByRunIdOrderByPositionAsc(UUID runId);

    List<AutomationActionRun> findAllByRunIdInOrderByRunIdAscPositionAsc(Collection<UUID> runIds);

    /**
     * Every run of these rule actions for one release, oldest run first: what a correction
     * offer asks of each action's history (ADR-0046, part 5). A retry reuses its row, so the
     * last row of an action is its latest delivery.
     */
    @Query(value = """
            SELECT action_run.* FROM automation_action_runs action_run
            JOIN automation_runs run ON run.id = action_run.run_id
            WHERE run.organization_id = :organizationId
              AND run.release_id = :releaseId
              AND action_run.rule_action_id IN (:ruleActionIds)
            ORDER BY run.created_at, run.id
            """, nativeQuery = true)
    List<AutomationActionRun> findAllForRuleActionsAndRelease(
            @Param("organizationId") UUID organizationId,
            @Param("releaseId") UUID releaseId,
            @Param("ruleActionIds") Collection<UUID> ruleActionIds
    );

    /**
     * For each rule action that ever delivered a note of this release, its latest delivery that
     * succeeded: what that destination holds now (ADR-0046).
     */
    @Query(value = """
            SELECT DISTINCT ON (action_run.rule_action_id) action_run.*
            FROM automation_action_runs action_run
            JOIN automation_runs run ON run.id = action_run.run_id
            WHERE run.release_id = :releaseId
              AND run.organization_id = :organizationId
              AND action_run.status = 'SUCCEEDED'
              AND action_run.note_content_snapshot IS NOT NULL
            ORDER BY action_run.rule_action_id, action_run.completed_at DESC, action_run.id
            """, nativeQuery = true)
    List<AutomationActionRun> findLatestDeliveries(
            @Param("organizationId") UUID organizationId,
            @Param("releaseId") UUID releaseId
    );

    /**
     * The next Action nobody else holds, from a Run that is neither finished nor being
     * cancelled, and only once every Action before it has succeeded. Locking the Action
     * row alone keeps two workers off the same delivery without blocking the Run. A correction
     * waits while links are being removed from the page it replaces, so the two never write
     * there at once.
     */
    @Query(value = """
            SELECT action_run.* FROM automation_action_runs action_run
            JOIN automation_runs run ON run.id = action_run.run_id
            WHERE action_run.status = 'PENDING'
              AND run.status IN ('PENDING', 'RUNNING')
              AND run.cancellation_requested = FALSE
              AND NOT EXISTS (
                  SELECT 1 FROM automation_action_runs previous
                  WHERE previous.run_id = action_run.run_id
                    AND previous.position < action_run.position
                    AND previous.status NOT IN ('SUCCEEDED', 'SKIPPED')
              )
              AND NOT EXISTS (
                  SELECT 1 FROM automation_action_runs corrected
                  JOIN automation_action_runs cleaned
                    ON cleaned.rule_action_id = corrected.rule_action_id
                   AND cleaned.external_reference = corrected.external_reference
                  WHERE corrected.id = action_run.corrects_action_run_id
                    AND cleaned.link_cleanup_status = 'RUNNING'
              )
            ORDER BY run.created_at, action_run.position
            LIMIT 1
            FOR UPDATE OF action_run SKIP LOCKED
            """, nativeQuery = true)
    Optional<AutomationActionRun> lockNextPending();

    /**
     * Deliveries cannot be repeated safely, so an Action whose worker stopped is never
     * released back to PENDING: it becomes UNKNOWN and waits for a person.
     */
    @Query(value = """
            SELECT id FROM automation_action_runs
            WHERE status = 'RUNNING' AND claimed_at < :staleBefore
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> findStaleRunningIds(@Param("staleBefore") Instant staleBefore);

    /**
     * The next page whose links Notion may have added to, oldest delivery first, unless a
     * correction is writing that page.
     */
    @Query(value = """
            SELECT delivery.* FROM automation_action_runs delivery
            WHERE delivery.link_cleanup_status = 'PENDING'
              AND NOT EXISTS (
                  SELECT 1 FROM automation_action_runs corrected
                  JOIN automation_action_runs correction ON correction.corrects_action_run_id = corrected.id
                  WHERE corrected.rule_action_id = delivery.rule_action_id
                    AND corrected.external_reference = delivery.external_reference
                    AND correction.status = 'RUNNING'
              )
            ORDER BY delivery.completed_at, delivery.id
            LIMIT 1
            FOR UPDATE OF delivery SKIP LOCKED
            """, nativeQuery = true)
    Optional<AutomationActionRun> lockNextLinkCleanup();

    /**
     * Every delivery that wrote this page, locked until the transaction ends. A correction and a
     * link step both hold a row of the page while they claim, and then ask again whether the
     * other runs: the query that found their work may have read an older state.
     */
    @Query(value = """
            SELECT id FROM automation_action_runs
            WHERE rule_action_id = :ruleActionId AND external_reference = :page
            ORDER BY id
            FOR UPDATE
            """, nativeQuery = true)
    List<UUID> lockDeliveriesOfPage(@Param("ruleActionId") UUID ruleActionId, @Param("page") String page);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM automation_action_runs
                WHERE rule_action_id = :ruleActionId AND external_reference = :page
                  AND link_cleanup_status = 'RUNNING')
            """, nativeQuery = true)
    boolean isRemovingLinksFromPage(@Param("ruleActionId") UUID ruleActionId, @Param("page") String page);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM automation_action_runs corrected
                JOIN automation_action_runs correction ON correction.corrects_action_run_id = corrected.id
                WHERE corrected.rule_action_id = :ruleActionId AND corrected.external_reference = :page
                  AND correction.status = 'RUNNING')
            """, nativeQuery = true)
    boolean isCorrectingPage(@Param("ruleActionId") UUID ruleActionId, @Param("page") String page);

    /** Drops the steps a correction that wrote the whole page again left nothing to do for. */
    @Modifying
    @Query(value = """
            UPDATE automation_action_runs
            SET link_cleanup_status = 'SUPERSEDED', link_cleanup_completed_at = :now
            WHERE rule_action_id = :ruleActionId AND external_reference = :page
              AND id <> :correctionId AND link_cleanup_status = 'PENDING'
            """, nativeQuery = true)
    void supersedeLinkCleanups(
            @Param("ruleActionId") UUID ruleActionId,
            @Param("page") String page,
            @Param("correctionId") UUID correctionId,
            @Param("now") Instant now
    );

    /** Steps whose worker stopped, which would otherwise hold up a correction of their page. */
    @Query(value = """
            SELECT id FROM automation_action_runs
            WHERE link_cleanup_status = 'RUNNING' AND link_cleanup_claimed_at < :staleBefore
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> findStaleLinkCleanupIds(@Param("staleBefore") Instant staleBefore);
}
