package com.hoangluongtran0309.releaseflow.automation;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Everything one delivery needs, copied out of the database when the Action was
 * claimed, so the provider is called with no transaction open. Never log this: it
 * carries the decrypted secret.
 */
record ActionCommand(
        UUID actionRunId,
        UUID organizationId,
        UUID projectId,
        UUID releaseId,
        String releaseVersion,
        String audienceName,
        String language,
        String noteContent,
        Map<String, String> configuration,
        String rawSecret,
        Correction correction
) {

    ActionCommand {
        configuration = Map.copyOf(configuration);
    }

    /** A delivery that corrects nothing: every run but a correction's. */
    ActionCommand(
            UUID actionRunId,
            UUID organizationId,
            UUID projectId,
            UUID releaseId,
            String releaseVersion,
            String audienceName,
            String language,
            String noteContent,
            Map<String, String> configuration,
            String rawSecret
    ) {
        this(actionRunId, organizationId, projectId, releaseId, releaseVersion, audienceName, language, noteContent,
                configuration, rawSecret, null);
    }

    /**
     * What a correction delivers beyond the note (ADR-0046, part 5): the successful delivery
     * it replaces and the audience's name as that delivery gave it, the revision of the note
     * it carries, the reason its run gives, and when its run was created, the day its
     * correction line names (amended 2026-12-13, part 1). A first delivery has none.
     *
     * <p>A destination edited in place also needs what is there now (amended 2026-12-13,
     * parts 1 and 2): the first delivery of the chain the corrected delivery ends, whose marker
     * the destination keeps; the note the corrected delivery carried and the SHA-256 of the
     * body it sent, null when it recorded none (V46); the SHA-256 of what this action run
     * itself sent on an earlier attempt, null when it sent nothing yet; and the link the
     * corrected delivery recorded, which names the page it wrote, null when it named none.
     */
    record Correction(UUID correctsActionRunId, String deliveredAudienceName, int noteRevision, String reason,
                      Instant correctedAt, UUID firstDeliveryActionRunId, String correctedNoteContent,
                      String correctedSentBodySha256, String sentBodySha256, String correctedExternalReference) {

        /** Whether the corrected delivery is the one that first wrote there. */
        boolean correctsTheFirstDelivery() {
            return correctsActionRunId.equals(firstDeliveryActionRunId);
        }

        /** A correction of a destination that is not edited in place. */
        Correction(UUID correctsActionRunId, String deliveredAudienceName, int noteRevision, String reason,
                   Instant correctedAt) {
            this(correctsActionRunId, deliveredAudienceName, noteRevision, reason, correctedAt, null, null, null,
                    null, null);
        }
    }

    @Override
    public String toString() {
        return "ActionCommand[actionRunId=%s, release=%s, secret=***]".formatted(actionRunId, releaseId);
    }
}
