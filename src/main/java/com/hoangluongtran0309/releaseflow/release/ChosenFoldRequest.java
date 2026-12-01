package com.hoangluongtran0309.releaseflow.release;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * A reviewer's own fold of a tracker change into a code change of the same release (ADR-0041,
 * amended 2026-11-30): which pair, how the tracker change leaves the release, and why.
 */
public class ChosenFoldRequest {

    @NotNull(message = "{validation.foldTrackerChange.required}")
    private UUID trackerChangeId;

    @NotNull(message = "{validation.foldCodeChange.required}")
    private UUID codeChangeId;

    private FoldDecisionRequest.Removal removal;

    @Size(max = 500, message = "{validation.exclusionReason.tooLong}")
    private String reason;

    public UUID getTrackerChangeId() {
        return trackerChangeId;
    }

    public void setTrackerChangeId(UUID trackerChangeId) {
        this.trackerChangeId = trackerChangeId;
    }

    public UUID getCodeChangeId() {
        return codeChangeId;
    }

    public void setCodeChangeId(UUID codeChangeId) {
        this.codeChangeId = codeChangeId;
    }

    public FoldDecisionRequest.Removal getRemoval() {
        return removal;
    }

    public void setRemoval(FoldDecisionRequest.Removal removal) {
        this.removal = removal;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason == null || reason.isBlank() ? null : reason.strip();
    }
}
