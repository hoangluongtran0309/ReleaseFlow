package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.audience.AudienceService;
import com.hoangluongtran0309.releaseflow.release.AudienceNoteView;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** What enabled publication rules would do with an approved release's current audience notes. */
@Component
public class PublicationActionPreview {

    private final AutomationRuleRepository rules;
    private final AutomationRuleActionRepository actions;
    private final AudienceService audiences;
    private final NoteDelivery delivery;

    PublicationActionPreview(AutomationRuleRepository rules, AutomationRuleActionRepository actions,
                             AudienceService audiences, NoteDelivery delivery) {
        this.rules = rules;
        this.actions = actions;
        this.audiences = audiences;
        this.delivery = delivery;
    }

    /**
     * {@code NOT_REACHED} is an action behind a failure in its rule: the worker never claims it,
     * and it stays pending in a run that ended failed, so it has no reason of its own.
     */
    public enum Outcome {
        SKIPPED,
        FAILED,
        NOT_REACHED
    }

    public record Warning(UUID ruleId, String ruleName, UUID ruleActionId, int position, ActionType actionType,
                          UUID audienceId, String audienceName, String language, Outcome outcome, String reason,
                          boolean stopsLaterActions) {

        public String messageKey() {
            return outcome == Outcome.NOT_REACHED
                    ? "ui.release.publicationNotReached"
                    : "ui.release.publicationReason." + reason;
        }
    }

    @Transactional(readOnly = true)
    public List<Warning> warnings(UUID organizationId, UUID projectId, UUID releaseId, List<AudienceNoteView> notes) {
        List<AutomationRule> matching = rules.forPublication(organizationId, projectId);
        if (matching.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> audienceNames = audiences.displayNames(organizationId);
        Map<NoteDelivery.Target, Optional<ActionResult>> decisions = new HashMap<>();
        List<Warning> warnings = new ArrayList<>();
        for (AutomationRule rule : matching) {
            // The worker claims an action only when everything before it succeeded or was
            // skipped, so nothing behind a failure is decided as if it would run.
            boolean stopped = false;
            for (AutomationRuleAction action : actions.findAllByRuleIdOrderByPositionAsc(rule.getId())) {
                var target = new NoteDelivery.Target(action.getAudienceId(), action.getTargetLanguage());
                Optional<AudienceNoteView> note = target.noteIn(notes);
                String audienceName = note.map(AudienceNoteView::audienceName)
                        .orElse(audienceNames.get(target.audienceId()));
                if (stopped) {
                    warnings.add(warning(rule, action, target, audienceName, Outcome.NOT_REACHED, null));
                    continue;
                }
                Optional<ActionResult> decision = decisions.computeIfAbsent(target,
                        key -> checkForPublication(organizationId, releaseId, key, note));
                if (decision.isPresent()) {
                    ActionResult result = decision.get();
                    Outcome outcome = result.outcome() == ExecutionStatus.FAILED ? Outcome.FAILED : Outcome.SKIPPED;
                    warnings.add(warning(rule, action, target, audienceName, outcome, result.errorCode()));
                    stopped = outcome == Outcome.FAILED;
                }
            }
        }
        return List.copyOf(warnings);
    }

    private static Warning warning(AutomationRule rule, AutomationRuleAction action, NoteDelivery.Target target,
                                   String audienceName, Outcome outcome, String reason) {
        return new Warning(rule.getId(), rule.getName(), action.getId(), action.getPosition(),
                action.getActionType(), target.audienceId(), audienceName, target.language(),
                outcome, reason, outcome == Outcome.FAILED);
    }

    private Optional<ActionResult> checkForPublication(UUID organizationId, UUID releaseId, NoteDelivery.Target target,
                                                       Optional<AudienceNoteView> note) {
        Optional<ActionResult> result = delivery.check(organizationId, releaseId, target,
                note.filter(NoteDelivery::ready).isPresent(), TriggerType.RELEASE_PUBLISHED);
        // Publication waits for every existing translation. Only an absent note can
        // still be missing when a publication run takes its snapshot.
        return result.filter(reason -> !ActionResult.NOTE_MISSING.equals(reason.errorCode()) || note.isEmpty());
    }
}
