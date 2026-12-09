package com.hoangluongtran0309.releaseflow.automation;

/**
 * How one delivery ended. {@code UNKNOWN} means the provider may have accepted it:
 * nothing may repeat such an Action without a person saying so.
 */
record ActionResult(ExecutionStatus outcome, String externalReference, String errorCode) {

    static final String OUTCOME_UNKNOWN = "execution_outcome_unknown";
    // The request provably never left, so nothing can have been delivered (ADR-0020).
    static final String DESTINATION_UNREACHABLE = "destination_unreachable";
    static final String NOTE_MISSING = "release_note_missing";
    static final String ACTION_UNSUPPORTED = "action_unsupported";
    static final String AUDIENCE_RETIRED = "audience_retired";
    static final String NOTHING_FOR_AUDIENCE = "nothing_for_audience";
    // A correction this destination cannot take, or one that names no delivery to replace.
    static final String CORRECTION_NOT_SUPPORTED = "correction_not_supported";

    static ActionResult succeeded(String externalReference) {
        return new ActionResult(ExecutionStatus.SUCCEEDED, externalReference, null);
    }

    static ActionResult failed(String errorCode) {
        return new ActionResult(ExecutionStatus.FAILED, null, errorCode);
    }

    /** Nothing was attempted, and the actions behind it still run (ADR-0044). */
    static ActionResult skipped(String reason) {
        return new ActionResult(ExecutionStatus.SKIPPED, null, reason);
    }

    static ActionResult unknown(String errorCode) {
        return new ActionResult(ExecutionStatus.UNKNOWN, null, errorCode);
    }
}
