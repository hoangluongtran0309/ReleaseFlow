package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.audience.AudienceService;
import com.hoangluongtran0309.releaseflow.project.SourceAccess;
import com.hoangluongtran0309.releaseflow.release.AudienceNoteView;
import com.hoangluongtran0309.releaseflow.release.ReleaseAccess;
import com.hoangluongtran0309.releaseflow.source.SourceType;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Turns a Rule and a release into a Run whose Actions carry everything the deliveries
 * need. It only reads and writes the database, so it is safe inside the transaction
 * that drains the outbox; the worker performs the deliveries afterwards.
 *
 * <p>An Action whose audience and language have no ready note is written all the same,
 * without one. It fails when the worker reaches it, which is the point: a Rule nobody
 * can carry out must not stop the release that triggered it. Its audience is then named
 * as it is called when the run is created, since there is no note to take the name from: a
 * retired audience never has one.
 */
@Component
class AutomationRunFactory {

    private final AutomationRunRepository runRepository;
    private final AutomationActionRunRepository actionRunRepository;
    private final AutomationRuleActionRepository ruleActionRepository;
    private final SourceAccess sourceAccess;
    private final AudienceService audienceService;
    private final Clock clock;

    AutomationRunFactory(
            AutomationRunRepository runRepository,
            AutomationActionRunRepository actionRunRepository,
            AutomationRuleActionRepository ruleActionRepository,
            SourceAccess sourceAccess,
            AudienceService audienceService,
            Clock clock
    ) {
        this.runRepository = runRepository;
        this.actionRunRepository = actionRunRepository;
        this.ruleActionRepository = ruleActionRepository;
        this.sourceAccess = sourceAccess;
        this.audienceService = audienceService;
        this.clock = clock;
    }

    AutomationRun create(
            AutomationRule rule,
            ReleaseAccess.ReleaseSnapshot release,
            TriggerType trigger,
            UUID requestId,
            UUID initiatedBy,
            String initiatorName,
            Instant scheduledFor
    ) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        AutomationRun run = runRepository.saveAndFlush(new AutomationRun(
                UUID.randomUUID(),
                rule,
                release.projectId(),
                release.releaseId(),
                release.version(),
                trigger,
                requestId,
                initiatedBy,
                initiatorName,
                scheduledFor,
                now
        ));
        List<AutomationRuleAction> actions = ruleActionRepository.findAllByRuleIdOrderByPositionAsc(rule.getId());
        Map<UUID, String> audienceNames = audienceService.displayNames(run.getOrganizationId());
        List<AutomationActionRun> actionRuns = actions.stream()
                .map(action -> actionRun(run, action, release, audienceNames))
                .toList();
        actionRunRepository.saveAllAndFlush(actionRuns);
        return run;
    }

    /**
     * A correction run (ADR-0046, part 5, amended 2026-12-13): only the actions a person picked,
     * each carrying its note's latest revision. A correction names the successful delivery it
     * replaces, keyed here by rule action; a first delivery, to an action that was only ever
     * skipped, names none. The reason is the run's, and is what each corrected destination
     * shows.
     */
    AutomationRun createCorrection(
            AutomationRule rule,
            ReleaseAccess.ReleaseSnapshot release,
            Map<UUID, UUID> correctedDeliveries,
            Set<UUID> firstDeliveries,
            UUID requestId,
            UUID initiatedBy,
            String initiatorName,
            String reason
    ) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        AutomationRun run = runRepository.saveAndFlush(new AutomationRun(
                UUID.randomUUID(),
                rule,
                release.projectId(),
                release.releaseId(),
                release.version(),
                TriggerType.CORRECTION,
                requestId,
                initiatedBy,
                initiatorName,
                null,
                reason,
                now
        ));
        Map<UUID, String> audienceNames = audienceService.displayNames(run.getOrganizationId());
        List<AutomationActionRun> actionRuns = ruleActionRepository.findAllByRuleIdOrderByPositionAsc(rule.getId())
                .stream()
                .filter(action -> correctedDeliveries.containsKey(action.getId()) || firstDeliveries.contains(action.getId()))
                .map(action -> {
                    AutomationActionRun actionRun = actionRun(run, action, release, audienceNames);
                    UUID corrected = correctedDeliveries.get(action.getId());
                    return corrected == null ? actionRun : actionRun.correcting(corrected);
                })
                .toList();
        actionRunRepository.saveAllAndFlush(actionRuns);
        return run;
    }

    private AutomationActionRun actionRun(
            AutomationRun run,
            AutomationRuleAction action,
            ReleaseAccess.ReleaseSnapshot release,
            Map<UUID, String> audienceNames
    ) {
        Optional<AudienceNoteView> note = new NoteDelivery.Target(action.getAudienceId(), action.getTargetLanguage())
                .noteIn(release.notes()).filter(NoteDelivery::ready);
        return new AutomationActionRun(
                UUID.randomUUID(),
                run.getId(),
                run.getOrganizationId(),
                action.getId(),
                action.getPosition(),
                action.getActionType(),
                action.getAudienceId(),
                note.map(AudienceNoteView::audienceName).orElseGet(() -> audienceName(action, audienceNames)),
                action.getTargetLanguage(),
                note.map(AudienceNoteView::content).orElse(null),
                note.map(AudienceNoteView::revision).orElse(null),
                configuration(action, release),
                action.getSecret()
        );
    }

    // An audience a rule action names cannot be deleted, so its ID is only a last resort.
    private static String audienceName(AutomationRuleAction action, Map<UUID, String> audienceNames) {
        return audienceNames.getOrDefault(action.getAudienceId(), action.getAudienceId().toString());
    }

    // A GitHub Release Action needs to know which repository the release belongs in: the
    // Project's one connected GitHub source, or, when none is connected, its one disconnected
    // source, so the Action fails as disconnected and can be retried once it is reconnected
    // (ADR-0042). Without either there is no answer, so the Action carries none and fails
    // when it runs.
    private Map<String, String> configuration(AutomationRuleAction action, ReleaseAccess.ReleaseSnapshot release) {
        Map<String, String> configuration = new LinkedHashMap<>(action.getConfiguration());
        if (action.getActionType() == ActionType.GITHUB_RELEASE) {
            sourceAccess.soleExternalKey(action.getOrganizationId(), release.projectId(), SourceType.GITHUB)
                    .ifPresent(repository -> configuration.put(GitHubReleaseActionExecutor.REPOSITORY, repository));
        }
        return configuration;
    }
}
