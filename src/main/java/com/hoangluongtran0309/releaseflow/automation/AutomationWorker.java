package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.release.ReleaseAccess;
import com.hoangluongtran0309.releaseflow.release.ReleaseStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns published releases into runs and carries out one delivery at a time. A claim
 * and a result are each written in a short transaction; the provider is called between
 * them, with nothing open.
 *
 * <p>Deliveries cannot be repeated safely, so this worker never retries by itself. An
 * action whose worker stopped becomes {@link ExecutionStatus#UNKNOWN} after
 * {@value #STALE_AFTER_MINUTES} minutes and waits for a person to decide.
 *
 * <p>When no delivery can be claimed, it removes the links Notion added to one delivered page
 * (ADR-0024, amended 2026-12-31). That step comes after the delivery's own outcome is recorded and
 * never changes it.
 */
@Component
class AutomationWorker {

    static final int STALE_AFTER_MINUTES = 5;
    static final Duration STALE_AFTER = Duration.ofMinutes(STALE_AFTER_MINUTES);
    static final Duration OUTBOX_STALE_AFTER = Duration.ofMinutes(10);
    static final int MAX_OUTBOX_ATTEMPTS = 3;
    static final Duration OUTBOX_RETRY_AFTER = Duration.ofMinutes(1);
    static final String UNEXPECTED_ERROR = "unexpected_error";
    static final String RELEASE_UNAVAILABLE = "release_unavailable";

    private static final Logger log = LoggerFactory.getLogger(AutomationWorker.class);

    private final AutomationRuleRepository ruleRepository;
    private final AutomationRunRepository runRepository;
    private final AutomationActionRunRepository actionRunRepository;
    private final AutomationPublishJobRepository publishJobRepository;
    private final AutomationRunFactory runFactory;
    private final AutomationSecrets secrets;
    private final ReleaseAccess releaseAccess;
    private final Map<ActionType, RuleActionExecutor> executors;
    private final TransactionTemplate transactionTemplate;
    private final AutomationMetrics metrics;
    private final NoteDelivery noteDelivery;
    private final NotionLinkCleaner linkCleaner;
    private final Clock clock;
    private final boolean enabled;

    AutomationWorker(
            AutomationRuleRepository ruleRepository,
            AutomationRunRepository runRepository,
            AutomationActionRunRepository actionRunRepository,
            AutomationPublishJobRepository publishJobRepository,
            AutomationRunFactory runFactory,
            AutomationSecrets secrets,
            ReleaseAccess releaseAccess,
            List<RuleActionExecutor> executors,
            AutomationMetrics metrics,
            NoteDelivery noteDelivery,
            NotionLinkCleaner linkCleaner,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${releaseflow.automation.worker-enabled}") boolean enabled
    ) {
        this.ruleRepository = ruleRepository;
        this.runRepository = runRepository;
        this.actionRunRepository = actionRunRepository;
        this.publishJobRepository = publishJobRepository;
        this.runFactory = runFactory;
        this.secrets = secrets;
        this.releaseAccess = releaseAccess;
        this.executors = executors.stream().collect(Collectors.toMap(
                RuleActionExecutor::actionType,
                Function.identity(),
                (first, second) -> {
                    throw new IllegalStateException("Two executors claim " + first.actionType() + ".");
                },
                () -> new EnumMap<>(ActionType.class)
        ));
        this.metrics = metrics;
        this.noteDelivery = noteDelivery;
        this.linkCleaner = linkCleaner;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "PT1S")
    void processDueWork() {
        if (!enabled) {
            return;
        }
        try {
            while (processOne()) {
                // Keep draining before sleeping again.
            }
        } catch (RuntimeException exception) {
            log.error("Automation stopped unexpectedly; it resumes on the next tick.", exception);
        }
    }

    /**
     * Works at most one thing: a publication waiting to become runs, one delivery, or, when no
     * delivery can be claimed, one page's links.
     *
     * @return whether there was something to do
     */
    boolean processOne() {
        recoverStale();
        if (createDueRuns()) {
            return true;
        }
        Optional<Claim> claim = transactionTemplate.execute(status -> claimNext());
        if (claim == null || claim.isEmpty()) {
            return removeAddedLinks();
        }
        ActionResult result = execute(claim.get());
        // Counted only after the outcome is durable, and never for a claim that went stale. A
        // skipped action attempted no delivery, so it is not a delivery outcome at all.
        if (finish(claim.get(), result) && result.outcome() != ExecutionStatus.SKIPPED) {
            metrics.recordExecution(claim.get().triggerType(), result.outcome());
        }
        return true;
    }

    // An Action nobody finished may already have been delivered, so it is never simply
    // offered again: it becomes UNKNOWN, and its Run with it.
    private void recoverStale() {
        Instant now = now();
        Map<TriggerType, Long> recovered = new EnumMap<>(TriggerType.class);
        transactionTemplate.executeWithoutResult(status -> {
            publishJobRepository.recoverStale(now.minus(OUTBOX_STALE_AFTER), now);
            abandonStaleLinkCleanups(now);
            List<UUID> stale = actionRunRepository.findStaleRunningIds(now.minus(STALE_AFTER));
            if (stale.isEmpty()) {
                return;
            }
            log.warn("Recovering {} automation action(s) whose worker stopped responding.", stale.size());
            actionRunRepository.findAllById(stale).forEach(action -> {
                action.markUnknown(ActionResult.OUTCOME_UNKNOWN, now);
                runRepository.findById(action.getRunId()).ifPresent(run -> {
                    run.settle(actionRunRepository.findAllByRunIdOrderByPositionAsc(run.getId()), now);
                    recovered.merge(run.getTriggerType(), 1L, Long::sum);
                });
            });
            actionRunRepository.flush();
            runRepository.flush();
        });
        // An abandoned delivery ends as unknown like any other, or the unknown rate lies.
        recovered.forEach((trigger, count) ->
                metrics.recordExecutions(trigger, ExecutionStatus.UNKNOWN, count));
    }

    // The delivery succeeded and stays so; only the page's links are left as they are.
    private void abandonStaleLinkCleanups(Instant now) {
        List<UUID> stale = actionRunRepository.findStaleLinkCleanupIds(now.minus(STALE_AFTER));
        if (stale.isEmpty()) {
            return;
        }
        log.warn("Closing {} Notion link step(s) whose worker stopped responding.", stale.size());
        actionRunRepository.findAllById(stale).forEach(action -> action.abandonLinkCleanup(now));
        actionRunRepository.flush();
    }

    /**
     * Removes the links Notion added to the next page, if one waits. Whatever happens, the
     * delivery stays as it was recorded.
     */
    private boolean removeAddedLinks() {
        Optional<Claim> claim = transactionTemplate.execute(status -> claimNextLinkCleanup());
        if (claim == null || claim.isEmpty()) {
            return false;
        }
        LinkCleanupResult result;
        try {
            result = linkCleaner.clean(claim.get().command(), claim.get().externalReference());
        } catch (RuntimeException exception) {
            log.error("Removing Notion's links after automation action {} ended without a result.",
                    claim.get().actionRunId(), exception);
            result = null;
        }
        LinkCleanupResult outcome = result;
        transactionTemplate.executeWithoutResult(status -> actionRunRepository.findById(claim.get().actionRunId())
                .filter(action -> action.isLinkCleanupClaimedAt(claim.get().claimedAt()))
                .ifPresent(action -> {
                    if (outcome == null) {
                        action.abandonLinkCleanup(now());
                    } else {
                        action.finishLinkCleanup(outcome, now());
                    }
                    actionRunRepository.flush();
                }));
        return true;
    }

    private Optional<Claim> claimNextLinkCleanup() {
        Instant now = now();
        return actionRunRepository.lockNextLinkCleanup()
                // Asked again under the page's lock: a correction may have been claimed meanwhile.
                .filter(action -> action.getExternalReference() == null || !actionRunRepository.isCorrectingPage(
                        action.getRuleActionId(), action.getExternalReference()))
                .map(action -> {
                    action.claimLinkCleanup(now);
                    actionRunRepository.flush();
                    return claim(action, runRepository.findById(action.getRunId()).orElseThrow(), now);
                });
    }

    /**
     * Turns the next published release into one Run per matching Rule. Creating Runs
     * is only database work, and it is idempotent per Rule and Release, so a claim
     * that is lost or rolled back simply happens again, at most
     * {@value #MAX_OUTBOX_ATTEMPTS} times.
     */
    private boolean createDueRuns() {
        Optional<OutboxClaim> claim = transactionTemplate.execute(status ->
                publishJobRepository.lockNextDue(now()).map(job -> {
                    job.claim(now());
                    publishJobRepository.flush();
                    return new OutboxClaim(
                            job.getId(), job.getOrganizationId(), job.getReleaseId(), job.getAttempts());
                }));
        if (claim == null || claim.isEmpty()) {
            return false;
        }
        try {
            transactionTemplate.executeWithoutResult(status -> createRuns(claim.get()));
        } catch (RuntimeException exception) {
            log.error("Could not create the automation runs of release {}.", claim.get().releaseId(), exception);
            completeOutbox(claim.get(), job -> {
                if (claim.get().attempt() >= MAX_OUTBOX_ATTEMPTS) {
                    job.fail(UNEXPECTED_ERROR, now());
                } else {
                    job.retryLater(UNEXPECTED_ERROR, now().plus(OUTBOX_RETRY_AFTER));
                }
            });
        }
        return true;
    }

    private void createRuns(OutboxClaim claim) {
        // The release is locked first, as wherever a run is created for it: a correction saved
        // meanwhile is in every run or in none.
        Optional<ReleaseAccess.ReleaseSnapshot> release =
                releaseAccess.lockForRun(claim.organizationId(), claim.releaseId());
        if (release.isEmpty() || release.get().status() != ReleaseStatus.PUBLISHED) {
            completeOutbox(claim, job -> job.fail(RELEASE_UNAVAILABLE, now()));
            return;
        }
        for (AutomationRule rule : ruleRepository.forPublication(claim.organizationId(), release.get().projectId())) {
            if (runRepository.existsByRuleIdAndReleaseIdAndTriggerType(
                    rule.getId(), claim.releaseId(), TriggerType.RELEASE_PUBLISHED)) {
                continue;
            }
            runFactory.create(rule, release.get(), TriggerType.RELEASE_PUBLISHED, null, null, null, null);
        }
        completeOutbox(claim, job -> job.succeed(now()));
    }

    private void completeOutbox(OutboxClaim claim, Consumer<AutomationPublishJob> result) {
        transactionTemplate.executeWithoutResult(status -> publishJobRepository.findById(claim.jobId())
                .ifPresent(job -> {
                    result.accept(job);
                    publishJobRepository.flush();
                }));
    }

    private Optional<Claim> claimNext() {
        Instant now = now();
        return actionRunRepository.lockNextPending().filter(this::ownsItsPage).map(action -> {
            action.claim(now);
            AutomationRun run = runRepository.findById(action.getRunId()).orElseThrow();
            run.actionClaimed(now);
            actionRunRepository.flush();
            runRepository.flush();
            return claim(action, run, now);
        });
    }

    // Asked again under the page's lock: a link step may have been claimed meanwhile. The
    // correction then waits for the next tick, when the query leaves it out.
    private boolean ownsItsPage(AutomationActionRun action) {
        if (action.getActionType() != ActionType.NOTION || action.getCorrectsActionRunId() == null) {
            return true;
        }
        String page = actionRunRepository.findById(action.getCorrectsActionRunId())
                .map(AutomationActionRun::getExternalReference).orElse(null);
        if (page == null) {
            return true;
        }
        actionRunRepository.lockDeliveriesOfPage(action.getRuleActionId(), page);
        return !actionRunRepository.isRemovingLinksFromPage(action.getRuleActionId(), page);
    }

    private Claim claim(AutomationActionRun action, AutomationRun run, Instant now) {
        ActionCommand.Correction correction = run.getTriggerType() != TriggerType.CORRECTION
                || action.getCorrectsActionRunId() == null
                ? null
                : correction(action, run);
        return new Claim(
                action.getId(),
                action.getOrganizationId(),
                run.getTriggerType(),
                run.getProjectId(),
                run.getReleaseId(),
                run.getReleaseVersionSnapshot(),
                action.getActionType(),
                action.getAudienceId(),
                action.getAudienceNameSnapshot(),
                action.getLanguageSnapshot(),
                action.getNoteContentSnapshot(),
                action.getConfigurationSnapshot(),
                secrets.decrypt(
                        action.getSecretSnapshot(),
                        action.getOrganizationId(),
                        run.getRuleId(),
                        action.getRuleActionId(),
                        action.getActionType()
                ),
                correction,
                action.getExternalReference(),
                now
        );
    }

    /**
     * What a correction carries beyond its note. The corrected delivery is the last success of
     * the same rule action, and following what each correction corrected ends at the delivery
     * that first wrote there, whose marker a GitHub Release keeps (ADR-0046, amended
     * 2026-12-13, part 1). Every link was written before the run that names it, so the chain
     * ends.
     */
    private ActionCommand.Correction correction(AutomationActionRun action, AutomationRun run) {
        Optional<AutomationActionRun> corrected = actionRunRepository.findById(action.getCorrectsActionRunId());
        AutomationActionRun first = corrected.orElse(null);
        while (first != null && first.getCorrectsActionRunId() != null) {
            first = actionRunRepository.findById(first.getCorrectsActionRunId()).orElse(null);
        }
        return new ActionCommand.Correction(
                action.getCorrectsActionRunId(),
                corrected.map(AutomationActionRun::getAudienceNameSnapshot).orElse(action.getAudienceNameSnapshot()),
                action.getNoteRevision(),
                run.getReason(),
                run.getCreatedAt(),
                first == null ? null : first.getId(),
                corrected.map(AutomationActionRun::getNoteContentSnapshot).orElse(null),
                corrected.map(AutomationActionRun::getSentBodySha256).orElse(null),
                action.getSentBodySha256(),
                corrected.map(AutomationActionRun::getExternalReference).orElse(null)
        );
    }

    private ActionResult execute(Claim claim) {
        Optional<ActionResult> result = noteDelivery.check(claim.organizationId(), claim.releaseId(),
                new NoteDelivery.Target(claim.audienceId(), claim.language()), claim.noteContent() != null,
                claim.correction() != null);
        if (result.isPresent()) {
            return result.get();
        }
        // A first delivery in a correction run is an ordinary delivery. A correction reaches every
        // destination but Zendesk, which the offer never offers; a run that names one anyway
        // fails without a call.
        if (claim.correction() != null && !AutomationCorrectionService.CORRECTABLE.contains(claim.actionType())) {
            return ActionResult.failed(ActionResult.CORRECTION_NOT_SUPPORTED);
        }
        RuleActionExecutor executor = executors.get(claim.actionType());
        if (executor == null) {
            return ActionResult.failed(ActionResult.ACTION_UNSUPPORTED);
        }
        try {
            return executor.execute(claim.command());
        } catch (RuntimeException exception) {
            // Nobody knows whether the provider acted, so nobody may repeat it alone.
            log.error("Automation action {} ended without a result.", claim.actionRunId(), exception);
            return ActionResult.unknown(UNEXPECTED_ERROR);
        }
    }

    // Applies the result if this worker still holds the claim, then advances the Run.
    /**
     * Applies the result if this worker still holds the claim.
     *
     * @return whether the outcome was recorded, so nothing is counted that was not written
     */
    private boolean finish(Claim claim, ActionResult result) {
        Instant now = now();
        Boolean applied = transactionTemplate.execute(status -> actionRunRepository.findById(claim.actionRunId())
                .filter(action -> action.isClaimedAt(claim.claimedAt()))
                .map(action -> {
                    if (result.sentBodySha256() != null) {
                        action.recordSentBody(result.sentBodySha256());
                    }
                    switch (result.outcome()) {
                        case SUCCEEDED -> {
                            action.succeed(result.externalReference(), now);
                            leaveLinksToAStep(action, result, now);
                        }
                        case FAILED -> action.fail(result.errorCode(), now);
                        case SKIPPED -> action.skip(result.errorCode(), now);
                        default -> action.markUnknown(result.errorCode(), now);
                    }
                    actionRunRepository.flush();
                    runRepository.findById(action.getRunId()).ifPresent(run -> {
                        List<AutomationActionRun> actions =
                                actionRunRepository.findAllByRunIdOrderByPositionAsc(run.getId());
                        if (run.isCancellationRequested()) {
                            actions.forEach(pending -> pending.cancelPending(now));
                        }
                        run.settle(actions, now);
                        runRepository.flush();
                        actionRunRepository.flush();
                    });
                    return true;
                })
                .orElse(false));
        return Boolean.TRUE.equals(applied);
    }

    // A correction wrote the whole page, so what an earlier delivery's step would have done is gone.
    private void leaveLinksToAStep(AutomationActionRun action, ActionResult result, Instant now) {
        if (action.getActionType() == ActionType.NOTION && action.getCorrectsActionRunId() != null
                && action.getExternalReference() != null) {
            actionRunRepository.supersedeLinkCleanups(action.getRuleActionId(), action.getExternalReference(),
                    action.getId(), now);
        }
        if (result.cleansLinks()) {
            action.awaitLinkCleanup();
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private record OutboxClaim(UUID jobId, UUID organizationId, UUID releaseId, int attempt) {
    }

    private record Claim(
            UUID actionRunId,
            UUID organizationId,
            TriggerType triggerType,
            UUID projectId,
            UUID releaseId,
            String releaseVersion,
            ActionType actionType,
            UUID audienceId,
            String audienceName,
            String language,
            String noteContent,
            Map<String, String> configuration,
            String rawSecret,
            ActionCommand.Correction correction,
            String externalReference,
            Instant claimedAt
    ) {

        private ActionCommand command() {
            return new ActionCommand(actionRunId, organizationId, projectId, releaseId, releaseVersion, audienceName,
                    language, noteContent, configuration, rawSecret, correction);
        }
    }
}
