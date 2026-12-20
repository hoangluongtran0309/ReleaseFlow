package com.hoangluongtran0309.releaseflow.automation;

/**
 * How one delivery ended. {@code UNKNOWN} means the provider may have accepted it:
 * nothing may repeat such an Action without a person saying so. A GitHub Release action
 * that made its write also says what it sent, which is recorded with the outcome (V46).
 */
record ActionResult(ExecutionStatus outcome, String externalReference, String errorCode, String sentBodySha256) {

    static final String OUTCOME_UNKNOWN = "execution_outcome_unknown";
    // The request provably never left, so nothing can have been delivered (ADR-0020).
    static final String DESTINATION_UNREACHABLE = "destination_unreachable";
    static final String NOTE_MISSING = "release_note_missing";
    static final String ACTION_UNSUPPORTED = "action_unsupported";
    static final String AUDIENCE_RETIRED = "audience_retired";
    static final String NOTHING_FOR_AUDIENCE = "nothing_for_audience";
    // A correction this destination cannot take yet (#88).
    static final String CORRECTION_NOT_SUPPORTED = "correction_not_supported";
    // A correction of a page the corrected delivery named no link for (ADR-0046, amended 2026-12-13).
    static final String CORRECTION_TARGET_UNKNOWN = "correction_target_unknown";
    // A correction's read of the page it edits failed; the read wrote nothing.
    static final String CORRECTION_READ_FAILED = "correction_read_failed";

    static ActionResult succeeded(String externalReference) {
        return new ActionResult(ExecutionStatus.SUCCEEDED, externalReference, null, null);
    }

    static ActionResult failed(String errorCode) {
        return new ActionResult(ExecutionStatus.FAILED, null, errorCode, null);
    }

    /** Nothing was attempted, and the actions behind it still run (ADR-0044). */
    static ActionResult skipped(String reason) {
        return new ActionResult(ExecutionStatus.SKIPPED, null, reason, null);
    }

    static ActionResult unknown(String errorCode) {
        return new ActionResult(ExecutionStatus.UNKNOWN, null, errorCode, null);
    }

    /** The same outcome, of a write that sent the body with this SHA-256. */
    ActionResult sent(String sha256) {
        return new ActionResult(outcome, externalReference, errorCode, sha256);
    }
}
